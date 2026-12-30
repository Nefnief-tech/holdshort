// The aircraft on the 3D map, drawn into the map's own picture. The shape comes from tools/map_plane.py.
import { MercatorCoordinate } from './maplibre-gl.mjs';

/** Metres from nose to tail, and how long it is on screen at least: true to scale it would be a speck. */
const LENGTH = 37.6, LEAST = 96;
/** Seen from an airport a flight at cruising height would be far out of the picture. */
const HIGHEST = 250;

const VERTEX = `#version 300 es
uniform mat4 u_matrix; uniform vec2 u_turn; uniform float u_flat;
in vec3 a_at; in vec3 a_normal; in float a_bright; in vec2 a_paint;
out vec3 v_normal; out float v_bright; out vec2 v_paint;
vec3 turned(vec3 p) { return vec3(p.x * u_turn.y + p.y * u_turn.x, p.y * u_turn.y - p.x * u_turn.x, p.z); }
void main() {
  vec3 p = turned(a_at / 100.0);
  if (u_flat > 0.5) p.z = 0.0;
  v_normal = turned(a_normal); v_bright = a_bright; v_paint = a_paint;
  gl_Position = u_matrix * vec4(p, 1.0);
}`;
const FRAGMENT = `#version 300 es
precision highp float;
uniform vec4 u_shadow; uniform float u_flat; uniform float u_opacity;
uniform sampler2D u_paint; uniform vec3 u_eye;
in vec3 v_normal; in float v_bright; in vec2 v_paint;  out vec4 color;
void main() {
  if (u_flat > 0.5) { color = u_shadow; return; }
  vec3 n = normalize(v_normal);
  // The shape doesn't say which side is out.
  if (dot(n, u_eye) < 0.0) n = -n;
  float light = 0.6 + 0.4 * max(0.0, dot(n, normalize(vec3(-0.5, -0.4, 0.8)))) + 0.12 * max(0.0, dot(n, normalize(vec3(0.7, 0.5, 0.2))));
  vec3 paint = v_bright > 0.99 ? texture(u_paint, v_paint).rgb : vec3(v_bright);
  float shine = pow(max(0.0, dot(n, normalize(normalize(vec3(-0.5, -0.4, 0.8)) + u_eye))), 40.0) * (v_bright < 0.15 ? 0.7 : 0.1);
  color = vec4(min(vec3(1.0), vec3(0.97, 0.98, 1.0) * paint * light * 1.08 + shine), 1.0) * u_opacity;
}`;

/** A map layer; [plane] says where it is: { lon, lat, heading, altitude in metres, opacity }, or nothing. */
export async function planeLayer(plane, dark) {
  const file = await (await fetch('plane.bin')).arrayBuffer();
  const paint = await createImageBitmap(await (await fetch('plane.jpg')).blob());
  const [vertices, corners] = new Uint32Array(file, 0, 2);
  let program, shape, map, picture;
  const at = {};
  return {
    id: 'plane', type: 'custom', renderingMode: '3d',
    onAdd(m, gl) {
      map = m;
      program = gl.createProgram();
      for (const [type, source] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, FRAGMENT]]) {
        const shader = gl.createShader(type);
        gl.shaderSource(shader, source);
        gl.compileShader(shader);
        gl.attachShader(program, shader);
      }
      gl.linkProgram(program);
      if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(program));
      for (const name of ['matrix', 'turn', 'flat', 'shadow', 'opacity', 'paint', 'eye']) at[name] = gl.getUniformLocation(program, `u_${name}`);
      shape = gl.createVertexArray();
      gl.bindVertexArray(shape);
      gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
      gl.bufferData(gl.ARRAY_BUFFER, new Uint8Array(file, 8, vertices * 14), gl.STATIC_DRAW);
      for (const [name, size, type, normal, offset] of [['at', 3, gl.SHORT, false, 0], ['normal', 3, gl.BYTE, true, 6], ['bright', 1, gl.UNSIGNED_BYTE, true, 9], ['paint', 2, gl.UNSIGNED_SHORT, true, 10]]) {
        const slot = gl.getAttribLocation(program, `a_${name}`);
        gl.enableVertexAttribArray(slot);
        gl.vertexAttribPointer(slot, size, type, normal, 14, offset);
      }
      gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, gl.createBuffer());
      gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint8Array(file, 8 + vertices * 14, corners * 2), gl.STATIC_DRAW);
      gl.bindVertexArray(null);
      picture = gl.createTexture();
      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, picture);
      // The map leaves these as it likes.
      gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
      gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, paint);
      gl.generateMipmap(gl.TEXTURE_2D);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR);
      const fine = gl.getExtension('EXT_texture_filter_anisotropic');
      if (fine) gl.texParameterf(gl.TEXTURE_2D, fine.TEXTURE_MAX_ANISOTROPY_EXT, 4);
    },
    render(gl, { defaultProjectionData: { fallbackMatrix } }) {
      const p = plane();
      if (!p) return;
      const pixel = 78271.517 * Math.cos(p.lat * Math.PI / 180) / 2 ** map.getZoom();
      const scale = Math.max(1, LEAST * pixel / LENGTH);
      const ground = MercatorCoordinate.fromLngLat([p.lon, p.lat], 0), unit = ground.meterInMercatorCoordinateUnits();
      // Metres right, forward and up from the aircraft; the map counts down to the south.
      const place = (height) => {
        const m = fallbackMatrix, k = unit * scale, out = new Float32Array(16);
        for (let i = 0; i < 4; i++) {
          out[i] = m[i] * k;
          out[4 + i] = -m[4 + i] * k;
          out[8 + i] = m[8 + i] * k;
          out[12 + i] = m[i] * ground.x + m[4 + i] * ground.y + m[8 + i] * height * unit + m[12 + i];
        }
        return out;
      };
      const turn = p.heading * Math.PI / 180;
      gl.useProgram(program);
      gl.bindVertexArray(shape);
      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, picture);
      gl.uniform1i(at.paint, 0);
      const tilt = map.getPitch() * Math.PI / 180, look = map.getBearing() * Math.PI / 180;
      gl.uniform3f(at.eye, -Math.sin(look) * Math.sin(tilt), -Math.cos(look) * Math.sin(tilt), Math.cos(tilt));
      gl.uniform2f(at.turn, Math.sin(turn), Math.cos(turn));
      gl.disable(gl.CULL_FACE);
      gl.enable(gl.BLEND);
      if (p.altitude > 0) {
        // The darker of shadow and ground, so that wings over the body don't count twice.
        gl.blendEquation(gl.MIN);
        gl.depthMask(false);
        gl.uniform1f(at.flat, 1);
        gl.uniform4f(at.shadow, ...(dark ? [0.05, 0.05, 0.06] : [0.66, 0.69, 0.72]), 1);
        gl.uniformMatrix4fv(at.matrix, false, place(0.5));
        gl.drawElements(gl.TRIANGLES, corners, gl.UNSIGNED_SHORT, 0);
        gl.blendEquation(gl.FUNC_ADD);
        gl.depthMask(true);
      }
      gl.uniform1f(at.flat, 0);
      gl.uniform1f(at.opacity, 1);
      gl.uniformMatrix4fv(at.matrix, false, place(Math.min(p.altitude, HIGHEST) + 2.5 * scale));
      if (p.opacity < 1) {
        // First only its depth, so that nothing inside shows through.
        gl.colorMask(false, false, false, false);
        gl.drawElements(gl.TRIANGLES, corners, gl.UNSIGNED_SHORT, 0);
        gl.colorMask(true, true, true, true);
        gl.depthFunc(gl.LEQUAL);
      }
      gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
      gl.uniform1f(at.opacity, p.opacity);
      gl.drawElements(gl.TRIANGLES, corners, gl.UNSIGNED_SHORT, 0);
      gl.bindVertexArray(null);
    },
  };
}
