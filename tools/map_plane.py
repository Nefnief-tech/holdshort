"""Makes the plane of the 3D map, app/src/main/assets/map/plane.bin: the A320 in its plain paint, with far fewer triangles.
blender -b --factory-startup -P tools/map_plane.py -- a320.f3ds plane.bin 64 1 x
Model and licence: see render_aircraft.py, whose setup this uses. Read by plane.js:
two 32-bit counts, vertices (three 16-bit centimetres: right, forward, up; three 8-bit normals; brightness, 255 for
what has paint; two 16-bit places in the paint), 16-bit corners. The paint, plane.jpg,
is made of the model's first and third picture: 2304 x 1536, the first 1536 wide on the left, the third 768 wide on the right at the top.
"""
import collections,os
here=os.path.dirname(os.path.abspath(__file__)); base=os.path.join(here,'render_aircraft.py')
setup=open(base).read().split('for livery in liveries:')[0]
exec(compile(setup,base,"exec"),globals())
def bright(name):
    if name=='glass': return 30
    rgb=re.findall(r'\d+',name) if name.startswith('plain') else []
    return min(250,max(45,round(sum(map(int,rgb))/3))) if rgb else 255
def spot(name,uv):
    u,v=(min(1,max(0,x)) for x in (uv[0],1-uv[1]))
    return tuple(round(x*65535) for x in ((u*2/3,v) if name=='t0' else (2/3+u/3,v/2)))
meshes=[o for o in sc.objects if o.type=='MESH']; full=sum(len(o.data.polygons) for o in meshes)
seen={}; corners=[]; faces=[]
for o in meshes:
    size=max(o.dimensions)
    # Nobody sees a bolt from there.
    if size<.35: continue
    bpy.context.view_layer.objects.active=o; o.select_set(True)
    name=o.data.materials[0].name; assert name=='glass' or name in ('t0','t2'),name
    # The body stays as it is, because fewer corners make its reflections patchy.
    if name=='t2':
        w=o.modifiers.new('w','WELD'); w.merge_threshold=.01
        m=o.modifiers.new('d','DECIMATE'); m.ratio=.5
    me=o.evaluated_get(bpy.context.evaluated_depsgraph_get()).to_mesh(); me.calc_loop_triangles(); uv=me.uv_layers[0].data; b=bright(name)
    for t in me.loop_triangles:
        a,b_,c=(me.vertices[me.loops[l].vertex_index].co.copy() for l in t.loops)
        faces.append(((b_-a).cross(c-a),[(p,(*(round(x*100) for x in p),),b,spot(name,uv[l].uv)) for p,l in zip((a,b_,c),t.loops)]))
# The model's own normals are wrong at nose and tail, and so is which side is out: each corner takes the
# mean of the faces around it that lie about the same way, turned to the same side. plane.js picks the side.
around=collections.defaultdict(list)
for face,three in faces:
    for at in {x[1] for x in three}: around[at].append(face)
for face,three in faces:
    if face.length<1e-9: continue
    f=face.normalized()
    for _,at,b,uv_ in three:
        n=Vector()
        for g in around[at]:
            d_=f.dot(g)
            if abs(d_)>.75*g.length: n+=g if d_>0 else -g
        n.normalize(); corners.append(seen.setdefault((*at,*(round(x*127) for x in n),b,*uv_),len(seen)))
assert len(seen)<65536
open(out,'wb').write(struct.pack('<2I',len(seen),len(corners))+b''.join(struct.pack('<3h3bB2H',*v) for v in seen)+struct.pack(f'<{len(corners)}H',*corners))
print('PLANE',full,'->',len(corners)//3,'triangles',len(seen),'vertices',os.path.getsize(out),'bytes',min(v[2] for v in seen),max(v[1] for v in seen))
