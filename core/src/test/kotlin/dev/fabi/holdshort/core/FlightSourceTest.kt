package dev.fabi.holdshort.core

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient

/** Fixtures follow the providers' published schemas; replace them with recorded responses when keys are at hand. */
class FlightSourceTest {
    private val server = MockWebServer()
    private val calls = mutableListOf<String>()
    private var aeroCode = 200
    private var receiverCode = 503
    private var keys = ApiKeys("a", "b", "c", "d")
    private var aircraft = """{"ac":[]}"""
    private var stack = fixture("aviationstack_flights.json")
    private var skyTrack = """{"icao24":"3c66a1","callsign":"DLH4YA  ",
        "path":[[1798380000,50.0,8.5,1000,200,false],[1798380600,49.0,7.0,null,null,false]]}"""
    private val clock = object : Clock() {
        var now = NOW

        override fun instant() = now

        override fun getZone() = ZoneOffset.UTC

        override fun withZone(zone: java.time.ZoneId) = this
    }
    private var budgetLeft = true
    private var nearby = """{"ac":[]}"""
    private var byAddress = """{"ac":[]}"""
    private var link: String? = null
    private var box: String? = null
    private val linkDates = mutableListOf<String?>()
    private var loginWorks = true
    private val trackTimes = mutableListOf<String?>()
    private var hexRoute: String? = null
    private val hours = mutableListOf<String?>()
    private val day = LocalDate.parse("2026-12-27")

    private fun fixture(name: String) = checkNotNull(javaClass.getResource("/$name")).readText()

    @BeforeTest fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                calls += path
                fun ok(name: String) = MockResponse(body = fixture(name))
                return when {
                    path.startsWith("/lol/") -> MockResponse(code = receiverCode)
                    path.startsWith("/fi/v2/hex/") -> MockResponse(body = byAddress)
                    path.startsWith("/fi/v3/lat/") -> MockResponse(body = nearby)
                    path.startsWith("/fi/v2/") -> MockResponse(body = aircraft)
                    path == "/meteo/forecast" -> {
                        hours += request.url.queryParameter("start_hour")
                        MockResponse(body = """{"hourly":{"time":[1],"temperature_2m":[13.6],"weather_code":[61]}}""")
                    }
                    path.startsWith("/hex/") ->
                        hexRoute?.let { MockResponse(body = """{"route":"$it"}""") } ?: MockResponse(code = 404)
                    path == "/db/aircraft/D-AIUA" -> MockResponse(
                        body = """{"response":{"aircraft":{"type":"A320 214","manufacturer":"Airbus","registration":"D-AIUA","mode_s":"3C66A1","icao_type":"A320",
                            "registered_owner":""}}}"""
                    )
                    path == "/db/callsign/LH1112" -> ok("adsbdb_route.json")
                    path == "/db/airline/EK" -> MockResponse(body = """{"response":[{"name":"Emirates","icao":"UAE","iata":"EK"}]}""")
                    path.startsWith("/db/") -> MockResponse(code = 404, body = """{"response":"unknown callsign"}""")
                    path.startsWith("/aero") && aeroCode != 200 -> MockResponse(code = aeroCode, body = "secret provider text")
                    path.endsWith("/track") -> ok("aeroapi_track.json")
                    path.startsWith("/aero/flights") -> ok("aeroapi_flights.json")
                    path.startsWith("/aero/schedules") -> ok("aeroapi_schedules.json")
                    path.startsWith("/link/") -> {
                        assertEquals("k", request.headers["x-api-key"])
                        linkDates += request.url.queryParameter("date")
                        link?.let { MockResponse(body = it) } ?: MockResponse(code = 404, body = """{"detail":"Flight not found."}""")
                    }
                    path.startsWith("/box/") -> {
                        assertEquals("r", request.headers["X-RapidAPI-Key"])
                        box?.let { MockResponse(body = it) } ?: MockResponse(code = 204)
                    }
                    path.startsWith("/av/") -> MockResponse(body = stack)
                    path == "/sky/tracks/all" -> {
                        trackTimes += request.url.queryParameter("time")
                        MockResponse(body = skyTrack)
                    }
                    path == "/token" && !loginWorks -> MockResponse(code = 401)
                    path == "/token" -> MockResponse(body = """{"access_token":"t","expires_in":1800}""")
                    request.headers["Authorization"] != "Bearer t" -> MockResponse(code = 401)
                    else -> ok("opensky_states.json")
                }
            }
        }
        server.start()
    }

    @AfterTest fun stop() = server.close()

    private fun source() = server.url("/").toString().let { base ->
        FlightSource(
            OkHttpClient(),
            { keys },
            { _, _, _ -> budgetLeft },
            clock,
            Endpoints(
                "${base}aero/",
                "${base}av/",
                "${base}sky/",
                "${base}token",
                "${base}db/",
                "${base}lol/",
                "${base}fi/v2/",
                "${base}meteo/", "${base}hex/", "${base}link/", "${base}box/"
            )
        )
    }

    @Test fun `search maps an AeroAPI flight`() = runTest {
        val f = source().search("LH1112", day).single()
        assertEquals("LH1112-2026-12-27-FRA", f.id)
        assertEquals(DEPARTS, f.departure.scheduled?.value)
        assertEquals(35, f.departure.delayMinutes)
        assertEquals("DLH4YA", f.callsign)
        assertEquals("1", f.departure.terminal?.value)
    }

    @Test fun `far dates use schedules only`() = runTest {
        val f = source().search("LH1112", LocalDate.parse("2027-01-20")).single()
        assertEquals("MAD", f.destination.iata)
        assertTrue(calls.single().startsWith("/aero/schedules/"))
    }

    @Test fun `one source answers, the next steps in only when it can not`() = runTest {
        keys = ApiKeys("a", "b", "c", "d", "k", "r")
        link = linkAnswer("Scheduled")
        box = boxAnswer("Expected")
        fun metered() = calls.map { it.substringBefore('/', it).ifEmpty { it.split('/')[1] } }.filter {
            it in
                listOf("aero", "link", "box", "av")
        }
        val s = source()
        // Which aircraft flies is another question, asked only once.
        val flight = flight().copy(expectedAt = NOW)
        assertEquals(null, s.refresh(flight).departure.gate, "a missing gate is no reason to ask somebody else")
        assertEquals(listOf("aero"), metered())

        // FlightAware is out of calls: SkyLink takes over, and FlightAware is left alone for a while.
        aeroCode = 429
        calls.clear()
        repeat(2) { assertEquals(Provider.SKYLINK, s.refresh(flight).departure.gate?.source) }
        assertEquals(listOf("aero", "link", "link"), metered())
        aeroCode = 200
        clock.now += mins(16)
        calls.clear()
        s.refresh(flight)
        assertEquals(listOf("aero"), metered())
    }

    @Test fun `aviationstack times are local although it says UTC`() = runTest {
        keys = ApiKeys(aviationstack = "b")
        // 14:10 mislabelled as UTC is really 13:10Z.
        assertEquals(DEPARTS, source().search("LH1112", day).single().departure.scheduled?.value)
    }

    @Test fun `falls back when the primary fails, and hides provider text when both do`() = runTest {
        aeroCode = 500
        assertEquals(Provider.AVIATIONSTACK, source().search("LH1112", day).single().status.source)
        aeroCode = 401
        val e = assertFailsWith<FlightException> { source().search("LH1112", day.plusDays(5)) }
        assertTrue("rejected your key" in e.message!!)
    }

    /** As answered in December 2026: leftovers and guesses included. */
    private fun linkAnswer(status: String, actual: String = "--:--", arrives: String = "16:35", day: String = "27 Dec") =
        """{"flight_number":"LH1112","airline":"Lufthansa","status":"$status","departure":{"airport":"FRA • Frankfurt",
            "airport_full":"Frankfurt International Airport","scheduled_time":"14:10","scheduled_date":"$day","actual_time":"$actual",
            "actual_date":"${if (actual == "--:--") "" else day}","terminal":"1","gate":"B44","checkin":"313"},
            "arrival":{"airport":"MAD • Madrid","airport_full":"Madrid Airport","scheduled_time":"16:50","scheduled_date":"$day",
            "estimated_time":"$arrives","estimated_date":"$day","terminal":"--","gate":"--","baggage":""}}"""

    @Test fun `SkyLink answers before Aviationstack and only real information is kept`() = runTest {
        keys = ApiKeys(aviationstack = "b", skylink = "k")
        link = linkAnswer("Scheduled")
        val f = source().search("LH1112", day).single()
        assertEquals("27-12-2026", linkDates.single())
        assertTrue(calls.none { it.startsWith("/av/") || it.startsWith("/aero") })
        assertEquals(Provider.SKYLINK, f.status.source)
        assertEquals(java.time.Instant.parse("2026-12-27T13:10:00Z"), f.departure.scheduled?.value)
        assertEquals("B44" to "1", f.departure.gate?.value to f.departure.terminal?.value)
        assertEquals(listOf(null, null, null), listOf(f.arrival.gate, f.arrival.terminal, f.arrival.baggage))
        // The early arrival is a guess before departure.
        assertEquals(null, f.arrival.estimated)
        assertEquals(null, f.departure.estimated)
        // Needed to hear the aircraft.
        assertEquals("DLH1112", f.callsign)

        assertEquals("UAE1", source().search("EK1", day).single().callsign)
        assertEquals(null, source().search("XX1", day).single().callsign)

        link = linkAnswer("Estimated 14:45", "14:45", "17:20")
        val late = source().refresh(f)
        assertEquals(35L to 30L, late.departure.delayMinutes to late.arrival.delayMinutes)
        assertEquals(null, late.departure.actual)
        link = linkAnswer("Departed 14:50", "14:50")
        val gone = source().refresh(late)
        assertEquals(FlightStatus.DEPARTED, gone.status.value)
        assertEquals(40, gone.departure.delayMinutes)
        assertEquals(-15, gone.arrival.delayMinutes)
        link = linkAnswer("Landed 16:30", "14:50")
        assertEquals(FlightStatus.LANDED, source().refresh(gone).status.value)
        link = linkAnswer("Cancelled", "18:45", "20:37")
        val off = source().search("LH1112", day).single()
        assertEquals(FlightStatus.CANCELLED, off.status.value)
        assertEquals(null, off.departure.estimated ?: off.departure.actual ?: off.arrival.estimated)
    }

    @Test fun `an aircraft with an unexpected callsign is found by its address`() = runTest {
        keys = ApiKeys(aviationstack = "b", skylink = "k")
        link = linkAnswer("Departed 14:12", "14:12")
        byAddress = """{"ac":[{"hex":"3c66a1","flight":"DLH4YA ","r":"D-AIUA","t":"A320","alt_baro":36000,"gs":430,"track":225,
            "lat":45.9,"lon":2.9}]}"""
        val s = source()
        val f = s.search("LH1112", day).single()
        assertEquals(listOf("DLH4YA", "3c66a1", "a320_DLH"), listOf(f.callsign, f.icao24, liveryOf(f)))
        assertEquals(2, s.track(f, paid = false).size)
        assertEquals(1, calls.count { it.startsWith("/av/") })
        // Known from now on: Aviationstack is left alone and the real callsign stays.
        assertEquals("DLH4YA", s.refresh(f).callsign)
        assertEquals(1, calls.count { it.startsWith("/av/") })
        assertEquals(45.9, s.position(f)?.lat)

        // Flying somewhere else: not this flight. And no more than one question an hour.
        byAddress = byAddress.replace("225", "45")
        stack = stack.replace("3C66A1", "")
        val lost = s.search("LH1112", day).single()
        assertEquals(null, lost.icao24)
        calls.clear()
        s.refresh(lost)
        assertTrue(calls.none { it.startsWith("/av/") })
    }

    @Test fun `an overdue flight nobody hears is looked for elsewhere`() = runTest {
        keys = ApiKeys(aviationstack = "b", skylink = "k")
        link = linkAnswer("Estimated 14:19", "14:19")
        val s = source()
        val known = s.search("LH1112", day).single().copy(aircraftType = "A320", icao24 = null)
        calls.clear()
        fun asked() = calls.count { it.startsWith("/av/") }
        clock.now = DEPARTS + mins(15)
        val waiting = s.refresh(known)
        assertEquals(0, asked())
        clock.now = DEPARTS + mins(25)
        // Aviationstack hasn't noticed either: ask again, but not with every refresh.
        val late = s.refresh(waiting)
        assertEquals(1 to FlightStatus.SCHEDULED, asked() to late.status.value)
        clock.now += mins(5)
        s.refresh(late)
        assertEquals(1, asked())

        clock.now += mins(16)
        stack = stack.replace("scheduled\",\"departure", "active\",\"departure")
            .replaceFirst("""actual":null""", """actual":"2026-12-27T14:46:00+00:00"""")
        byAddress = """{"ac":[{"hex":"3c66a1","flight":"DLH4YA ","r":"D-AIUA","t":"A320","alt_baro":28000,"gs":430,"track":225,
            "lat":49.0,"lon":7.0}]}"""
        val flying = s.refresh(late)
        assertEquals(2, asked())
        assertEquals(FlightState.IN_AIR to "DLH4YA", stateOf(flying, NOW) to flying.callsign)
        assertEquals(36L, flying.departure.delayMinutes)
        assertEquals(listOf("LH1112 departed"), detectChanges(Baseline.of(late), flying).first.map { it.title }.take(1))
        // SkyLink still lags, and Aviationstack is left alone from here on.
        clock.now += mins(30)
        assertEquals(FlightState.IN_AIR, stateOf(s.refresh(flying), NOW))
        assertEquals(2, asked())
    }

    @Test fun `a flight that takes off under another callsign is found around the airport`() = runTest {
        keys = ApiKeys(skylink = "k")
        link = linkAnswer("Scheduled")
        hexRoute = "EDDF-LEMD"
        val s = source()
        val known = s.search("LH1112", day).single()
        fun plane(callsign: String, hex: String, altitude: String = "9000") =
            """{"hex":"$hex","flight":"$callsign ","r":"D-AIUA","t":"A320","alt_baro":$altitude,"gs":280,"lat":49.9,"lon":8.3}"""
        nearby = """{"ac":[${plane("DLH4YA", "3c66a1")},${plane("DLH99", "3c66a2")},${plane("RYR4YA", "4c0001")}]}"""

        // Long before departure nobody looks for it.
        assertEquals(FlightStatus.SCHEDULED, s.refresh(known).status.value)
        assertTrue(calls.none { "/lat/" in it })

        // Another flight number and another airline are not it.
        clock.now = DEPARTS + mins(2)
        val flying = s.refresh(known)
        assertEquals(FlightState.IN_AIR to "DLH4YA", stateOf(flying, clock.now) to flying.callsign)
        assertEquals("3c66a1", flying.icao24)
        assertEquals(1, calls.count { it == "/hex/route/icao/DLH4YA" })
        assertTrue(calls.none { it == "/hex/route/icao/DLH99" || it == "/hex/route/icao/RYR4YA" })

        // Watching the map finds it too, without a paid call.
        val watching = source()
        calls.clear()
        val at = watching.position(known)
        assertEquals("DLH4YA", watching.recognise(known).callsign)
        assertEquals(FlightStatus.EN_ROUTE, heard(watching.recognise(known), at, clock.now).status.value)
        assertTrue(calls.none { it.startsWith("/link/") })

        // Two that fit could be either, and another route is neither.
        nearby = """{"ac":[${plane("DLH4YA", "3c66a1")},${plane("DLH7KC", "3c66a3")}]}"""
        assertEquals(null, source().position(known))
        nearby = """{"ac":[${plane("DLH4YA", "3c66a1")}]}"""
        hexRoute = "LEMD-EDDF"
        assertEquals(null, source().position(known))
    }

    @Test fun `a flight SkyLink does not know falls through to Aviationstack`() = runTest {
        keys = ApiKeys(aviationstack = "b", skylink = "k")
        assertEquals(Provider.AVIATIONSTACK, source().search("LH1112", day).single().status.source)
        // An answer for another day is not this flight.
        link = linkAnswer("Scheduled", day = "28 Dec")
        assertEquals(Provider.AVIATIONSTACK, source().search("LH1112", day).single().status.source)
        val e = assertFailsWith<FlightException> { source().search("LH1112", day.plusDays(9)) }
        assertTrue("AeroDataBox key" in e.message!!)
    }

    private fun boxAnswer(status: String, date: String = "2026-12-27", share: String = "IsOperator") = """[{"number":"LH 1112",
        "status":"$status","codeshareStatus":"$share","callSign":"DLH4YA","isCargo":false,"lastUpdatedUtc":"2026-12-27 12:00Z",
        "aircraft":{"reg":"D-AIUA","modeS":"3C66A1","model":"Airbus A320"},
        "departure":{"airport":{"iata":"FRA","icao":"EDDF","name":"Frankfurt"},"quality":["Basic","Live"],"terminal":"1","gate":"B12",
            "scheduledTime":{"utc":"$date 13:10Z","local":"$date 14:10+01:00"},
            "revisedTime":{"utc":"$date 13:45Z","local":"$date 14:45+01:00"}},
        "arrival":{"airport":{"iata":"MAD","icao":"LEMD","name":"Madrid"},"quality":["Basic"],"baggageBelt":"",
            "scheduledTime":{"utc":"$date 15:50Z","local":"$date 16:50+01:00"},
            "predictedTime":{"utc":"$date 15:20Z","local":"$date 16:20+01:00"}}}]"""

    @Test fun `AeroDataBox knows flights far ahead and what is only expected stays an estimate`() = runTest {
        keys = ApiKeys(aeroDataBox = "r", skylink = "k")
        box = boxAnswer("Expected", "2027-02-10")
        val far = LocalDate.parse("2027-02-10")
        val f = source().search("LH1112", far).single()
        assertEquals(listOf("2027-02-10", "FRA", "MAD"), listOf(f.date, f.origin.iata, f.destination.iata))
        assertEquals(java.time.Instant.parse("2027-02-10T13:10:00Z"), f.departure.scheduled?.value)
        assertEquals(java.time.Instant.parse("2027-02-10T13:45:00Z"), f.departure.estimated?.value)
        assertEquals(null, f.departure.actual)
        // A forecast from the past is not shown, nor is an empty belt.
        assertEquals(listOf(null, null), listOf(f.arrival.estimated, f.arrival.baggage))
        assertEquals("B12", f.departure.gate?.value)

        fun report(status: String) = WireJson.decodeFromString<List<BoxFlight>>(boxAnswer(status)).single().toReport(NOW, "LH1112")!!
        assertEquals(java.time.Instant.parse("2026-12-27T13:45:00Z"), report("EnRoute").departure.actual)
        assertEquals(null, report("Canceled").departure.estimated)
        assertEquals(FlightStatus.UNKNOWN, report("CanceledUncertain").status)
        box = null
        assertTrue(source().search("LH1112", far).isEmpty())
        // It only answers when SkyLink has nothing.
        box = boxAnswer("Expected")
        link = linkAnswer("Scheduled")
        calls.clear()
        source().search("LH1112", day)
        assertTrue(calls.none { it.startsWith("/box/") })
    }

    @Test fun `AeroDataBox tells the callsign of an aircraft nobody heard`() = runTest {
        keys = ApiKeys(aviationstack = "b", skylink = "k", aeroDataBox = "r")
        link = linkAnswer("Departed 14:12", "14:12")
        box = boxAnswer("EnRoute")
        val f = source().search("LH1112", day).single()
        assertEquals(listOf("DLH4YA", "3c66a1", "D-AIUA"), listOf(f.callsign, f.icao24, f.registration))
        assertTrue(calls.none { it.startsWith("/av/") })
    }

    @Test fun `the expected aircraft is asked for once, and the last one is only a hint`() = runTest {
        keys = ApiKeys(aviationstack = "b", skylink = "k")
        link = linkAnswer("Scheduled")
        // The free list only knows it by registration here.
        val today = stack.substringAfter("\"data\":[").substringBeforeLast("]}").replace("3C66A1", "")
        val given = """{"registration":"D-AIUA","iata":"A320","icao":"A320","icao24":""}"""
        assertTrue(given in today)
        val unknown = today.replace(given, "null")
        val yesterday = today.replace("2026-12-27", "2026-12-26")
        stack = """{"data":[$unknown,$yesterday]}"""
        val s = source()
        val added = s.search("LH1112", day).single()
        assertTrue(calls.none { it.startsWith("/av/") }, "searching alone costs nothing extra")
        val hint = s.refresh(added)
        assertEquals(listOf(null, null, null, "A320"), listOf(hint.aircraftType, hint.registration, hint.icao24, hint.usualType))
        assertEquals("a320_DLH", liveryOf(hint))
        assertEquals("A320", s.refresh(hint).usualType)
        assertEquals(1, calls.count { it.startsWith("/av/") })

        stack = """{"data":[$today,$yesterday]}"""
        assertEquals(listOf("A320", "D-AIUA"), s.expect(added).let { listOf(it.aircraftType, it.registration) })
        // Without a connection or calls left, the one try is not used up.
        budgetLeft = false
        assertEquals(added, source().expect(added))
        // Too far ahead for anybody to know.
        budgetLeft = true
        val later = added.copy(date = "2026-12-30")
        assertEquals(later, source().expect(later))
    }

    @Test fun `SkyLink days without a year land in the right one`() {
        val answer = WireJson.decodeFromString<SkyFlight>(linkAnswer("Scheduled", day = "1 Jan"))
        assertEquals("2027-01-01", answer.toReport(NOW, "LH1112", LocalDate.parse("2026-12-31"))?.date)
    }

    @Test fun `free sources name the aircraft type when the paid one does not`() = runTest {
        aeroCode = 500
        val given = """{"registration":"D-AIUA","iata":"A320","icao":"A320","icao24":"3C66A1"}"""
        assertTrue(given in stack)
        val full = stack
        // Only the registration is known: looked up.
        stack = full.replace(given, """{"registration":"D-AIUA","iata":"320","icao":"","icao24":""}""")
        assertEquals("a320_DLH", liveryOf(source().search("LH1112", day).single()))
        // Nothing is known, but it is in the air: heard.
        stack = full.replace(given, "null").replace("scheduled\",\"departure", "active\",\"departure")
        assertEquals(null, source().search("LH1112", day).single().aircraftType)
        aircraft = """{"ac":[{"hex":"3c65c2","r":"D-AINB","t":"A20N","alt_baro":36000,"gs":430,"track":225,"lat":45.9,"lon":2.9}]}"""
        val f = source().search("LH1112", day).single()
        assertEquals("a320_DLH", liveryOf(f))
        assertEquals("D-AINB", f.registration)
        // A saved flight gets it on refresh.
        assertEquals("A20N", source().refresh(f.copy(aircraftType = null)).aircraftType)
        // The same callsign flying the other way is another flight.
        aircraft = aircraft.replace("225", "45")
        assertEquals(null, source().search("LH1112", day).single().aircraftType)
    }

    @Test fun `an aircraft heard on its way counts as departed even if the paid source lags`() = runTest {
        aeroCode = 500
        val s = source()
        val known = s.search("LH1112", day).single()
        fun heard(alt: String, lat: Double, lon: Double) =
            """{"ac":[{"hex":"3c66a1","r":"D-AIUA","t":"A320","alt_baro":$alt,"gs":430,"track":225,"lat":$lat,"lon":$lon}]}"""
        aircraft = heard("36000", 45.9, 2.9)
        // More than an hour before departure this callsign can only be another flight.
        assertEquals(FlightStatus.SCHEDULED, s.refresh(known).status.value)
        clock.now += mins(120)
        val flying = s.refresh(known)
        assertEquals(FlightStatus.EN_ROUTE, flying.status.value)
        assertEquals(Provider.ADSB_FI, flying.status.source)
        assertEquals(known.arrival.best, flying.arrival.best)
        assertFalse(flying.keyless)
        assertEquals("a320_DLH", liveryOf(flying))
        // The paid source still says scheduled: it stays in the air, and lands when heard on the ground there.
        aircraft = """{"ac":[]}"""
        assertEquals(FlightStatus.EN_ROUTE, s.refresh(flying).status.value)
        aircraft = heard("\"ground\"", 40.49, -3.57)
        assertEquals(FlightStatus.LANDED, s.refresh(flying).status.value)
    }

    @Test fun `untidy Aviationstack fields still lead to the image and the flown path`() = runTest {
        aeroCode = 500
        loginWorks = false
        aircraft = """{"ac":[{"hex":"3c66a1","r":"D-AIUA","t":"A20N","alt_baro":36000,"gs":430,"track":225,"lat":45.9,"lon":2.9}]}"""
        skyTrack = skyTrack.replace("DLH4YA", "DLH1112")
        val messy = stack.replace("scheduled\",\"departure", "active\",\"departure").replace(""""icao":"A320"""", """"icao":"320"""")
        for (icao in listOf("\"dlh1112 \"", "null", "\"\"")) {
            stack = messy.replace("\"DLH1112\"", icao)
            assertTrue(stack != messy)
            val s = source()
            val f = s.search("LH1112", day).single()
            assertEquals("DLH1112", f.callsign)
            assertEquals("a320_DLH", liveryOf(f))
            assertEquals(2, s.track(f, paid = false).size)
        }
    }

    @Test fun `a partner airline's entry never replaces the airline that flies`() = runTest {
        aeroCode = 500
        val own = stack.substringAfter("\"data\":[").substringBeforeLast("]}").replace("3C66A1", "")
        val number = """"flight":{"number":"1112","iata":"LH1112","icao":"DLH1112","codeshared":null}"""
        assertTrue(number in own)
        val operating = """{"airline_icao":"dlh","flight_number":"1112","flight_iata":"lh1112","flight_icao":"dlh1112"}"""
        val sold = """"flight":{"number":"5273","iata":"WY5273","icao":"OMA5273","codeshared":"""
        val partner = own.replace(number, "$sold$operating}")
        val unmarked = own.replace(number, "${sold}null}")
        for (entries in listOf("$partner,$own", "$own,$partner", partner, "$unmarked,$own")) {
            stack = """{"data":[$entries]}"""
            val f = source().search("LH1112", day).single()
            assertEquals("LH1112" to "DLH1112", f.ident to f.callsign)
            assertEquals("a320_DLH", liveryOf(f))
        }
    }

    @Test fun `no budget means no requests`() = runTest {
        budgetLeft = false
        assertFailsWith<FlightException> { source().refresh(flight()) }
        assertTrue(calls.isEmpty())
    }

    @Test fun `on the way to the gate only free sources are asked`() = runTest {
        aeroCode = 500
        val s = source()
        val known = s.search("LH1112", day).single()
        clock.now = known.arrival.best!! + mins(5)
        val landed = known.copy(
            status = known.status.copy(value = FlightStatus.LANDED),
            taxiing = Sourced(true, Provider.ADSB_FI, clock.now)
        )
        fun rolling(knots: Int) =
            """{"ac":[{"hex":"3c66a1","r":"D-AIUA","t":"A320","alt_baro":"ground","gs":$knots,"lat":40.49,"lon":-3.57}]}"""
        aircraft = rolling(14)
        calls.clear()
        assertEquals(FlightState.TAXIING, stateOf(s.refresh(landed), NOW))
        assertTrue(calls.all { it.startsWith("/lol/") || it.startsWith("/fi/") || it.startsWith("/db/") }, "$calls")
        aircraft = rolling(0)
        assertEquals(FlightState.LANDED, stateOf(s.refresh(landed), NOW))
        assertTrue(calls.any { it.startsWith("/av/") })
    }

    @Test fun `on the ground OpenSky is not paid for a position`() = runTest {
        val s = source()
        val f = s.search("LH1112", day).single()
        calls.clear()
        assertEquals(null, s.position(f))
        assertTrue(calls.none { it.startsWith("/sky") })
    }

    private suspend fun FlightSource.flying() =
        search("LH1112", day).single().let { it.copy(status = it.status.copy(value = FlightStatus.EN_ROUTE)) }

    @Test fun `position matches by callsign and is cached`() = runTest {
        val s = source()
        val f = s.flying()
        val p = s.position(f)!!
        assertEquals(48.1, p.lat)
        assertEquals(35_000, p.altitudeFt)
        calls.clear()
        s.position(f)
        assertTrue(calls.isEmpty())
        assertEquals(35_000, s.track(f, paid = true).single().altitudeFt)
    }

    @Test fun `the aircraft for the next flight is found on its way here, without a paid question`() = runTest {
        val s = source()
        val f = flight().copy(registration = "D-AIUA")
        hexRoute = "LEMD-EDDF"
        byAddress = """{"ac":[{"hex":"3c66a1","flight":"DLH4YA ","alt_baro":36000,"gs":430,"track":45,"lat":45.9,"lon":2.9}]}"""
        val coming = s.inbound(f)!!
        assertEquals("MAD" to "FRA", coming.leg?.let { it.first.iata to it.second.iata })
        val (title, detail) = inboundText(coming, f, metric = true)
        assertEquals("Your plane is coming from Madrid", title)
        assertTrue(Regex("""Lands about 1[34]:\d\d · \d+ km away""").matches(detail), detail)
        assertTrue(calls.all { c -> listOf("/lol/", "/fi/", "/db/", "/hex/").any { c.startsWith(it) } }, "$calls")

        // The route list is wrong: it flies the other way. Then only say what is seen.
        byAddress = byAddress.replace(":45,", ":225,")
        assertNull(s.inbound(f)!!.leg)
        assertNull(s.inbound(f)!!.lands)

        byAddress = """{"ac":[{"hex":"3c66a1","alt_baro":"ground","gs":0,"lat":50.04,"lon":8.56}]}"""
        assertEquals("Your plane is in Frankfurt am Main" to "D-AIUA", inboundText(s.inbound(f)!!, f, true))
        byAddress = byAddress.replace("50.04", "40.49").replace("8.56", "-3.57")
        assertEquals("Your plane is still in Madrid", inboundText(s.inbound(f)!!, f, true).first)
        byAddress = """{"ac":[]}"""
        assertEquals("No signal from your plane", inboundText(s.inbound(f)!!, f, true).first)
    }

    @Test fun `no aircraft is looked for when it isn't known, too early, or already flying`() = runTest {
        val s = source()
        assertNull(s.inbound(flight()))
        assertNull(s.inbound(flight(FlightStatus.EN_ROUTE).copy(registration = "D-AIUA")))
        clock.now = DEPARTS - mins(13 * 60)
        assertNull(s.inbound(flight().copy(registration = "D-AIUA")))
        assertTrue(calls.isEmpty(), "$calls")
    }

    @Test fun `free receivers are asked every time, OpenSky far less often`() = runTest {
        val s = source()
        val f = s.flying()
        assertEquals(Provider.OPENSKY, s.position(f)?.source)
        calls.clear()
        clock.now += java.time.Duration.ofSeconds(5)
        assertEquals(Provider.OPENSKY, s.position(f)?.source)
        assertTrue(calls.any { it.startsWith("/fi/") } && calls.none { it.startsWith("/sky") }, "$calls")
        clock.now += java.time.Duration.ofSeconds(26)
        s.position(f)
        assertTrue(calls.any { it.startsWith("/sky") })
        aircraft = """{"ac":[{"hex":"3c66a1","alt_baro":36000,"gs":430.2,"track":225,"lat":45.9,"lon":2.9}]}"""
        clock.now += java.time.Duration.ofSeconds(5)
        assertEquals(45.9, s.position(f)?.lat)
    }

    @Test fun `a receiver that is asked too often gets a minute of rest`() = runTest {
        receiverCode = 429
        val s = source()
        val f = s.flying()
        s.position(f)
        calls.clear()
        clock.now += java.time.Duration.ofSeconds(5)
        s.position(f)
        assertTrue(calls.none { it.startsWith("/lol/") } && calls.any { it.startsWith("/fi/") }, "$calls")
        clock.now += mins(1)
        s.position(f)
        assertTrue(calls.any { it.startsWith("/lol/") })
    }

    @Test fun `flown path is free from OpenSky, cached, and only for the right flight`() = runTest {
        val s = source()
        val f = s.flying()
        calls.clear()
        val path = s.track(f, paid = false)
        assertEquals(listOf(3280, null), path.map { it.altitudeFt })
        assertEquals(50.0 to 8.5, path.first().lat to path.first().lon)
        assertTrue(calls.none { it.startsWith("/aero") })
        calls.clear()
        assertEquals(path, s.track(f, paid = false))
        assertTrue(calls.isEmpty())
        skyTrack = skyTrack.replace("DLH4YA", "DLH999")
        assertTrue(source().track(f, paid = false).isEmpty())
    }

    @Test fun `the path of a landed flight needs a login and has to be the right one`() = runTest {
        val f = flight(FlightStatus.LANDED).copy(callsign = "DLH4YA", icao24 = "3c66a1")
        val s = source()
        assertEquals(2, s.flownPath(f)?.size)
        // Asked for the middle of the flight, not for whatever the aircraft does now.
        val middle = (f.departure.best!!.epochSecond + f.arrival.best!!.epochSecond) / 2
        assertEquals(middle.toString(), trackTimes.single())
        assertEquals(null, s.flownPath(f), "the caller keeps it; not paid for twice")
        assertEquals(1, trackTimes.size)
        assertEquals(null, source().flownPath(flight(FlightStatus.EN_ROUTE).copy(icao24 = "3c66a1")))
        skyTrack = skyTrack.replace("50.0,8.5", "10.0,8.5")
        assertEquals(null, source().flownPath(f))
        trackTimes.clear()
        clock.now += java.time.Duration.ofDays(10)
        assertEquals(null, source().flownPath(f))
        clock.now -= java.time.Duration.ofDays(10)
        loginWorks = false
        assertEquals(null, source().flownPath(f))
        assertTrue(trackTimes.isEmpty())
    }

    @Test fun `older paths cost more, and too much from ten days on`() {
        assertEquals(listOf(4, 30, 180, 300, 600, null), listOf(0L, 1L, 2L, 4L, 9L, 10L).map(::pastTrackCost))
    }

    @Test fun `the aircraft decides when free routes disagree`() = runTest {
        keys = ApiKeys()
        val today = LocalDate.now(clock)
        // One list says Frankfurt to Madrid, the other the way back and on to Oslo.
        hexRoute = "LEMD-EDDF-ENGM"
        assertEquals(listOf("MAD", "FRA"), source().search("LH1112", today).map { it.origin.iata })
        fun over(track: Int) = """{"ac":[{"hex":"3c66a1","alt_baro":36000,"gs":430,"track":$track,"lat":45.9,"lon":2.9}]}"""
        aircraft = over(225)
        assertEquals("FRA" to "MAD", source().search("LH1112", today).single().let { it.origin.iata to it.destination.iata })
        aircraft = over(45)
        assertEquals("MAD" to "FRA", source().search("LH1112", today).single().let { it.origin.iata to it.destination.iata })
    }

    @Test fun `extras describe the weather at the right hour and the aircraft`() = runTest {
        val at = Sourced(java.time.Instant.parse("2026-12-27T14:40:00Z"), Provider.AEROAPI, NOW)
        val f = flight().let {
            it.copy(registration = "D-AIUA", icao24 = null, departure = it.departure.copy(estimated = at, actual = null))
        }
        val e = source().extras(f)
        assertEquals("2026-12-27T15:00", hours.first())
        assertEquals(Weather(13.6, Sky.RAIN), e.departureWeather?.value)
        assertEquals(Aircraft("Airbus A320 214", "D-AIUA", null), e.aircraft?.value)
        // Unknown aircraft: nothing is made up.
        assertEquals(null, source().extras(f.copy(registration = "X")).aircraft)
    }

    @Test fun `sun is up at noon, down at midnight, and low at sunset`() {
        fun sun(time: String) = sunElevation(51.48, 0.0, java.time.Instant.parse(time))
        assertEquals(62.0, sun("2026-06-21T12:00:00Z"), 0.5)
        assertEquals(15.1, sun("2026-12-21T12:00:00Z"), 0.5)
        assertEquals(-62.0, sun("2026-12-21T00:00:00Z"), 0.5)
        assertEquals(0.0, sun("2026-03-20T18:12:00Z"), 1.0)
    }

    @Test fun `the sky at home follows the clock of the time zone`() {
        fun sun(time: String, zone: String) = sunHere(java.time.Instant.parse(time), java.time.ZoneId.of(zone))
        assertTrue(sun("2026-06-21T11:00:00Z", "Europe/Berlin") > 60)
        assertTrue(sun("2026-06-21T11:00:00Z", "Asia/Tokyo") < 20)
        assertTrue(sun("2026-06-21T11:00:00Z", "Pacific/Auckland") < 0)
    }

    @Test fun `listening every second keeps the path short and its end current`() {
        fun at(s: Long) = AircraftPosition(50.0 + s / 1000.0, 8.0, null, null, null, NOW.plusSeconds(s), Provider.ADSB_LOL)
        val path = (0L..60).fold(emptyList<AircraftPosition>()) { trail, s -> extend(trail, at(s)) }
        assertEquals(listOf(0L, 10, 20, 30, 40, 50, 60), path.map { it.at.epochSecond - NOW.epochSecond })
        assertEquals(path + at(63), extend(path, at(63)))
        assertEquals(path, extend(path, at(60).copy(at = NOW.plusSeconds(70))))
    }

    @Test fun `flown path is cut where the aircraft was not heard`() {
        fun at(minute: Long) = AircraftPosition(50.0, 8.0, null, null, null, NOW + mins(minute), Provider.OPENSKY)
        assertEquals(listOf(2, 3), flownLegs(listOf(at(0), at(10), at(60), at(61), at(80), at(200))).map { it.size })
        assertTrue(flownLegs(emptyList()).isEmpty())
    }

    @Test fun `one missed signal does not stop the search`() = runTest {
        keys = ApiKeys()
        val s = source()
        val f = s.search("LH1112", day).single()
        assertEquals(null, s.position(f))
        clock.now += mins(1)
        aircraft = """{"ac":[{"hex":"3c66a1","alt_baro":36000,"gs":430.2,"track":225,"lat":45.9,"lon":2.9}]}"""
        assertEquals(45.9, s.position(f)?.lat)
    }

    @Test fun `without keys only free services are asked`() = runTest {
        keys = ApiKeys()
        val s = source()
        val waiting = s.search("LH1112", day).single()
        assertEquals(FlightState.WAITING, stateOf(waiting, NOW))
        assertEquals("DLH1112", waiting.callsign)
        // adsb.lol is down in this test, so the second receiver network has to answer.
        aircraft = """{"ac":[{"hex":"3c66a1","r":"D-AIUA","t":"A320","alt_baro":36000,"gs":430.2,"track":225,"lat":45.9,"lon":2.9}]}"""
        val flying = s.refresh(waiting)
        assertEquals(FlightStatus.EN_ROUTE, flying.status.value)
        assertEquals(Provider.ADSB_FI, flying.arrival.estimated?.source)
        assertTrue(calls.all { call -> listOf("/db/", "/hex/", "/lol/", "/fi/").any(call::startsWith) }, "$calls")
        assertTrue(s.search("XX999", day).isEmpty())
    }
}
