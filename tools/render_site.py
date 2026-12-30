"""Renders the A320 in Holdshort's own paint for the website: one way round it, frame by frame.
GPU=OPTIX blender -b --factory-startup -P tools/render_site.py -- a320.f3ds OUTPUT_DIR WIDTH SAMPLES a320_plain.jpg
FRAMES=0,30 renders only those. LANDING=1 renders the landing at the airport. Then neon.py on OUTPUT_DIR. Model and licence: see render_aircraft.py, whose setup this uses.
"""
import math,os,sys
here=os.path.dirname(os.path.abspath(__file__)); base=os.path.join(here,'render_aircraft.py')
setup=open(base).read().split('for livery in liveries:')[0]
exec(compile(setup,base,"exec"),globals())
paint.image=bpy.data.images.load(liveries[0]); cover(SPOTS.get('a320_plain',[]))
# The fin is neon with the hold-short marking across it: two solid lines, two dashed.
nt=T[0].node_tree; b=nt.nodes['Principled BSDF']; old=b.inputs['Base Color'].links[0].from_socket
geo=nt.nodes.new('ShaderNodeNewGeometry'); xyz=nt.nodes.new('ShaderNodeSeparateXYZ'); nt.links.new(geo.outputs['Position'],xyz.inputs[0])
def m(op,a,c):
    n=nt.nodes.new('ShaderNodeMath'); n.operation=op
    for i,v in enumerate((a,c)):
        if isinstance(v,(int,float)): n.inputs[i].default_value=v
        else: nt.links.new(v,n.inputs[i])
    return n.outputs[0]
def both(*x):
    r=x[0]
    for y in x[1:]: r=m('MULTIPLY',r,y)
    return r
def mix(f,a,rgb):
    n=nt.nodes.new('ShaderNodeMix'); n.data_type='RGBA'; nt.links.new(f,n.inputs[0]); nt.links.new(a,n.inputs[6]); n.inputs[7].default_value=(*rgb,1); return n.outputs[2]
X,Y,Z=xyz.outputs; tail=min(p[1] for p in P); top=max(p[2] for p in P)
print('BOUNDS',tail,max(p[1] for p in P),min(p[2] for p in P),top)
FIN=float(os.environ.get('FIN',top-5.6))
fin=both(m('GREATER_THAN',Z,m('ADD',FIN,m('MULTIPLY',m('SUBTRACT',Y,tail),.06))),m('LESS_THAN',Y,tail+9.5),m('LESS_THAN',m('ABSOLUTE',X,0),.6))
col=mix(fin,old,(.60,1.0,.0))
# Lines lean with the front edge of the fin.
s=m('ADD',Y,m('MULTIPLY',m('SUBTRACT',Z,FIN),.72))
for i in range(4):
    a=tail+5.0-i*.62
    band=both(fin,m('GREATER_THAN',s,a),m('LESS_THAN',s,a+.3))
    if i>1: band=both(band,m('LESS_THAN',m('FRACT',m('MULTIPLY',Z,1.1),0),.55))
    col=mix(band,col,(.004,.005,.006))
nt.links.new(col,b.inputs['Base Color'])
# A little light of its own keeps the neon neon.
glow=both(fin,.55); nt.links.new(col,b.inputs['Emission Color']); nt.links.new(glow,b.inputs['Emission Strength'])
if os.environ.get('LANDING'):
    # LANDING=1 renders the landing instead: from above like the airport it lands at, turning in until it lies along the runway, with its wheels down.
    # The model has no landing gear, so these are plain wheels and legs where an A320 has them.
    low=min(p[2] for p in P); nose=max(p[1] for p in P); ground=low-.65
    def solid(name,rgb,rough):
        q=bpy.data.materials.new(name); q.use_nodes=True; n=q.node_tree.nodes['Principled BSDF']; n.inputs['Base Color'].default_value=(*rgb,1); n.inputs['Roughness'].default_value=rough; return q
    tyre,steel=solid('tyre',(.012,.012,.013),.8),solid('steel',(.45,.46,.48),.35)
    def rod(a,c,r,mat):
        a,c=Vector(a)*k0,Vector(c)*k0; bpy.ops.mesh.primitive_cylinder_add(vertices=40,radius=r*k0,depth=(c-a).length,location=(a+c)/2)
        o=bpy.context.object; o.rotation_euler=(c-a).to_track_quat('Z','Y').to_euler(); o.data.materials.append(mat)
    for x,y,r,gap,up in ((3.8,nose-17.7,.58,.46,2.6),(-3.8,nose-17.7,.58,.46,2.6),(0,nose-5.1,.38,.25,2.4)):
        rod((x,y,ground+r),(x,y,ground+r+up),.13,steel)
        for s_ in (-1,1):
            rod((x+s_*gap-.2,y,ground+r),(x+s_*gap+.2,y,ground+r),r,tyre); rod((x+s_*gap-.215,y,ground+r),(x+s_*gap+.215,y,ground+r),r*.5,steel)
    N_=24; el=math.radians(28); D=92; want=os.environ.get('FRAMES'); want=[int(x) for x in want.split(',')] if want else range(N_)
    for i in want:
        az=math.radians(50+40*i/(N_-1)); shot(f'{i:03d}',(D*math.cos(el)*math.sin(az),D*math.cos(el)*math.cos(az),D*math.sin(el)),(0,0,1.2),.5,lens=74)
    sys.exit()
N_=72; want=os.environ.get('FRAMES'); want=[int(x) for x in want.split(',')] if want else range(int(os.environ.get('FROM',0)),N_)
ease=lambda t:t*t*(3-2*t)
for i in want:
    t=i/(N_-1); az=math.radians(18+142*t); el=math.radians(-9+20*ease(t)); D=92
    loc=(D*math.cos(el)*math.sin(az),D*math.cos(el)*math.cos(az),D*math.sin(el))
    shot(f'{i:03d}',loc,(0,0,1.2),.5,lens=74)
