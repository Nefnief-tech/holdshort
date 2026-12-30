"""Renders the aircraft images in app/src/main/assets/aircraft.

Models and paint: FlightTrace (github.com/flypigJ/flightrace-3d-assets, commit 2c89a04), made from FlightGear and
FGMEMBERS work under GPLv2. A shell is a 4-byte length plus zlib data; unpack it first. The registration
is painted over, because one image stands for every aircraft of that type.
The spots are in aircraft_registrations.txt, as left, right, top and bottom in the 1200 x 480 side view.
Three more numbers are the colour to use instead, where the paint itself is torn (the A380 tails).
Look at every new type before using it: gear doors sit elsewhere on each model.

GPU=OPTIX blender -b --factory-startup -P tools/render_aircraft.py -- a320.f3ds OUTPUT_DIR WIDTH SAMPLES a320_DLH.jpg [a320_BAW.jpg ...]
Then: magick X_side.png -trim +repage -resize 900x -quality 84 X_side.webp, and 1100x for X_angle.
X_plain is the paint built into the model, taken out as X_plain.jpg (brightened for the A220s: -level 0,78%).
The A340 and MD-11 models have torn windows and open doors, so they are left out.
The Delta paints of the A220s and the 757 come out of repair_delta.py. LATAM is always LAN, also where the paint file is called TAM. The app finds an image by its name, see Livery.kt.
"""
import array,bpy,os,re,struct,sys,tempfile
from mathutils import Vector
from mathutils.geometry import barycentric_transform
src,out,width,samples,*liveries=sys.argv[sys.argv.index('--')+1:]
model=os.path.basename(src).split('.')[0]; width=int(width)
d=open(src,'rb').read(); nv,ni,_,parts=struct.unpack('<2I2H',d[8:20]); S=struct.unpack('<f',d[20:24])[0]
isize=2 if nv<65536 else 4; idx=len(d)-isize*ni; vb=idx-nv*20; gs=vb-parts*16
V=list(struct.iter_unpack('<4h4b2f',d[vb:idx])); I=struct.unpack(f'<{ni}{"H" if isize==2 else "I"}',d[idx:])
P=[(v[0]*S,-v[2]*S,v[1]*S) for v in V]; N=[(v[4]/127,-v[6]/127,v[5]/127) for v in V]
length=max(p[1] for p in P)-min(p[1] for p in P); k0=length/37.6  # the camera and lights were set up on an A320
def door(m,mid):
    x,y,z=abs(mid.x),mid.y,mid.z
    return m=='a320' and x>2.4 and z<-1.35 and .2<y<2.8
bpy.ops.wm.read_factory_settings(use_empty=True); sc=bpy.context.scene
def mat(name,img=None,col=(1,1,1,1),glass=False,rough=.32):
    m=bpy.data.materials.new(name); m.use_nodes=True; n=m.node_tree.nodes; b=n['Principled BSDF']
    b.inputs['Roughness'].default_value=.08 if glass else rough; b.inputs['Coat Weight'].default_value=.35; b.inputs['Coat Roughness'].default_value=.1
    if img: t=n.new('ShaderNodeTexImage'); t.image=bpy.data.images.load(img); m.node_tree.links.new(t.outputs['Color'],b.inputs['Base Color'])
    else: b.inputs['Base Color'].default_value=col
    return m
# Pictures sit one after another, each behind its size. The first is the built-in paint, which the livery replaces.
tmp=tempfile.mkdtemp(); T={}; at=60; i=0
while m:=re.compile(rb'\xff\xd8\xff|\x89PNG').search(d,at,gs):
    size=struct.unpack('<I',d[m.start()-4:m.start()])[0]; at=m.start()+size
    p=f'{tmp}/{i}.'+('png' if d[m.start()]==0x89 else 'jpg'); open(p,'wb').write(d[m.start():at]); T[i]=mat(f't{i}',p); i+=1
paint=next(n for n in T[0].node_tree.nodes if n.type=='TEX_IMAGE')
T['cowl']=mat('cowl',f'{tmp}/1.jpg' if os.path.exists(f'{tmp}/1.jpg') else f'{tmp}/1.png') if 1 in T else None  # A220 engines, outside the paint
T['g']=mat('glass',col=(.006,.01,.02,1),glass=True)
def plain(rgb):
    lin=tuple((c/255)**2.2 for c in rgb)
    return T.setdefault(rgb,mat(f'plain{rgb}',col=(.75,.77,.8,1) if rgb==(255,255,255) else (*lin,1)))
for k in range(parts):
    t,f,r,g,b,a,s,n=struct.unpack('<hH4B2I',d[gs+16*k:gs+16*k+16])
    if f&4 or (model=='a320' and k==0): continue
    t3=[]
    for q in range(s,s+n,3):
        A,B,C=(Vector(P[i]) for i in I[q:q+3]); face=(B-A).cross(C-A)
        if face.length<1e-9: continue
        if t!=2 and door(model,(A+B+C)/3): continue
        tri=I[q:q+3]
        # Some parts are wound the other way round; trust the stored normals.
        t3+=tri if face.dot(sum((Vector(N[i]) for i in tri),Vector()))>=0 else (tri[0],tri[2],tri[1])
    if not t3: continue
    n=len(t3); u=sorted(set(t3)); at={x:i for i,x in enumerate(u)}
    me=bpy.data.meshes.new(f'p{k}'); me.from_pydata([P[x] for x in u],[],[tuple(at[x] for x in t3[q:q+3]) for q in range(0,n,3)])
    uv=me.uv_layers.new()
    for l in me.loops: v=V[u[l.vertex_index]]; uv.data[l.index].uv=(v[8],1-v[9])
    me.update()
    me.polygons.foreach_set("use_smooth",[True]*len(me.polygons)); cn=[None]*len(me.loops)
    for f_ in me.polygons:
        for li in f_.loop_indices:
            v=Vector(N[u[me.loops[li].vertex_index]]); cn[li]=v if v.dot(f_.normal)>=0 else -v
    me.normals_split_custom_set(cn)
    if t==1 and not f and model in ('a220','a221'): t='cowl'
    me.materials.append(T['g'] if f&0x300==0x300 else T[t] if t=='cowl' or t>=0 else plain((r,g,b))); sc.collection.objects.link(bpy.data.objects.new(f'p{k}',me))
w=bpy.data.worlds.new('w'); sc.world=w; w.use_nodes=True; w.node_tree.nodes['Background'].inputs[0].default_value=(.75,.83,1,1); w.node_tree.nodes['Background'].inputs[1].default_value=.5
def area(loc,size,e):
    loc=Vector(loc)*k0; l=bpy.data.lights.new('a','AREA'); l.size=size*k0; l.energy=e*k0*k0; o=bpy.data.objects.new('a',l); o.location=loc; o.rotation_euler=(-loc).to_track_quat('-Z','Y').to_euler(); sc.collection.objects.link(o)
area((30,15,40),25,11000); area((45,30,6),20,4200); area((-30,-30,25),15,7000)
sc.render.engine='CYCLES'; sc.cycles.samples=int(samples); sc.cycles.use_denoising=True; sc.render.film_transparent=True; sc.view_settings.view_transform='AgX'; sc.view_settings.look='AgX - Medium High Contrast'
if os.environ.get('GPU'):
    pr=bpy.context.preferences.addons['cycles'].preferences; pr.compute_device_type=os.environ['GPU']; pr.get_devices(); sc.cycles.device='GPU'; sc.cycles.denoising_use_gpu=True
    for dev in pr.devices: dev.use=dev.type==os.environ['GPU']
sc.render.use_persistent_data=True; sc.render.threads_mode='FIXED'; sc.render.threads=int(os.environ.get('THREADS',max(2,(os.cpu_count() or 4)-4)))
cam=bpy.data.cameras.new('c'); cam.clip_end=1000; co=bpy.data.objects.new('c',cam); sc.collection.objects.link(co); sc.camera=co
def shot(name,loc,aim,ratio,lens=None,ortho=None):
    loc=Vector(loc)*k0; aim=Vector(aim)*k0
    co.location=loc; co.rotation_euler=(aim-loc).to_track_quat('-Z','Y').to_euler()
    if ortho: cam.type='ORTHO'; cam.ortho_scale=ortho*k0
    else: cam.type='PERSP'; cam.lens=lens
    sc.render.resolution_x=width; sc.render.resolution_y=int(width*ratio); sc.render.filepath=f'{out}/{name}.png'; bpy.ops.render.render(write_still=True)
SPOTS={}
for l in open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'aircraft_registrations.txt')):
    n,*v=l.split(); SPOTS.setdefault(n,[]).append([float(x) for x in v])
def cover(spots):
    """Hides each spot under the paint around it."""
    nt=T[0].node_tree; nodes=nt.nodes; bsdf=nodes['Principled BSDF']; made=[]; colour=paint.outputs['Color']
    if spots:
        im=paint.image; W,H=im.size; px=array.array('f',bytes(4*W*H*4)); im.pixels.foreach_get(px); bpy.context.view_layer.update(); dg=bpy.context.evaluated_depsgraph_get()
        geo=nodes.new('ShaderNodeNewGeometry'); xyz=nodes.new('ShaderNodeSeparateXYZ'); nt.links.new(geo.outputs['Position'],xyz.inputs[0]); made+=[geo,xyz]
    for l,r,t,b,*fixed in spots:
        u=39.5*k0/1200; y0,y1=(l-600)*u,(r-600)*u; z1,z0=2.4*k0-(t-240)*u,2.4*k0-(b-240)*u; seen=[]; xs=[]
        for i in range(13):
            for y,z in ((y0+(y1-y0)*i/12,z1+u),(y0+(y1-y0)*i/12,z0-u),(y0-2*u,z0+(z1-z0)*i/12),(y1+2*u,z0+(z1-z0)*i/12)):
                hit,at,_,face,ob,_=sc.ray_cast(dg,Vector((50*k0,y,z)),Vector((-1,0,0)))
                if not hit or ob.data.materials[0]!=T[0]: continue
                me=ob.data; f=me.polygons[face]; A,B,C=(me.vertices[v].co for v in f.vertices); a,b_,c=(me.uv_layers[0].data[q].uv.to_3d() for q in f.loop_indices)
                uv=barycentric_transform(at,A,B,C,a,b_,c); q=4*(int(uv.y%1*(H-1))*W+int(uv.x%1*(W-1))); seen.append(tuple(px[q:q+3])); xs.append(at.x)
        if not seen: print('NO PAINT AT',l,t); continue
        # The most typical colour around it, so that a flag or a window next to it doesn't count.
        rgb=min(seen,key=lambda c:sorted(sum(abs(p-q) for p,q in zip(c,o)) for o in seen)[len(seen)//2]); rgb=fixed or rgb; xs.sort(); mid=xs[len(xs)//2]
        print('COVER',l,t,[round(c,2) for c in rgb])
        inside=None
        for axis,lo,hi in (('X',mid-.8*k0,mid+.8*k0),('Y',y0,y1),('Z',z0,z1)):
            for op,limit in (('GREATER_THAN',lo),('LESS_THAN',hi)):
                m=nodes.new('ShaderNodeMath'); m.operation=op; m.inputs[1].default_value=limit; nt.links.new(xyz.outputs[axis],m.inputs[0]); made.append(m)
                if inside: j=nodes.new('ShaderNodeMath'); j.operation='MULTIPLY'; nt.links.new(inside,j.inputs[0]); nt.links.new(m.outputs[0],j.inputs[1]); made.append(j); m=j
                inside=m.outputs[0]
        x=nodes.new('ShaderNodeMix'); x.data_type='RGBA'; made.append(x)
        nt.links.new(inside,x.inputs[0]); nt.links.new(colour,x.inputs[6]); x.inputs[7].default_value=(*(c/12.92 if c<=.04045 else ((c+.055)/1.055)**2.4 for c in rgb),1); colour=x.outputs[2]
    nt.links.new(colour,bsdf.inputs['Base Color']); return made
for livery in liveries:
    name=os.path.basename(livery).rsplit('.',1)[0]; paint.image=bpy.data.images.load(livery); made=cover(SPOTS.get(name,[]))
    if name in ('a220_DAL','a221_DAL'):
        nt=T['cowl'].node_tree; b=nt.nodes['Principled BSDF']; [nt.links.remove(l) for l in list(b.inputs['Base Color'].links)]; b.inputs['Base Color'].default_value=(.0012,.013,.042,1)
    shot(f'{name}_side',(80,0,2.4),(0,0,2.4),.4,ortho=39.5)
    if not os.environ.get('DRAFT'): shot(f'{name}_angle',(62,58,16),(0,0,1),.55,lens=74)
    for n in made: T[0].node_tree.nodes.remove(n)
