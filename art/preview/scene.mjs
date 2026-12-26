import * as T from '/three.module.js'
const load = key => fetch('/'+key+'.json').then(r=>r.json())
const [layout, art, tokens] = await Promise.all(['bodies','room-art','tokens'].map(load))
const query = new URLSearchParams(location.search)
const palette = tokens.options[(Number(query.get('palette'))||tokens.provisional)-1].hex
const view = query.get('view') || 'table-before'
const fixed = view.endsWith('all-fixes')
const after = !view.endsWith('before')
const occupied = new Set(after && !fixed ? ['sleep','wayOut'] : [])
const inside = view.startsWith('inside')
const low = view.includes('low')
const pieces = view==='pieces'
const distanceCheck=view.startsWith('distance')
const samples = Number(query.get('samples'))||12
const rad = T.MathUtils.degToRad
const canvas = document.querySelector('canvas')
canvas.width = pieces?2400:1920
canvas.height = pieces?2240:1080
const ctx = canvas.getContext('2d')
const gl = new T.WebGLRenderer({antialias:pieces||samples<10,preserveDrawingBuffer:true,alpha:true})
gl.shadowMap.enabled=true
gl.shadowMap.type=T.PCFShadowMap
const cube=new T.BoxGeometry()
const materials = Object.fromEntries(Object.entries(palette).map(([k,v])=>[k,new T.MeshLambertMaterial({color:v})]))
// Hand poses for stills only. The app continues to supply each whole pose.
const posed = {
 shelf:{centre:[.964,.16,-1.109],roll:90},
 cupboard:{centre:[-.929,.58,-.075],roll:-90},
 lamp:{centre:[-1.458,.763,1.35],roll:31}
}
function groupFor(id,study=false) {
 const spec=art.bodies[id]||art.fittings[id]
 const body=layout.items[id]
 const scenePart=new T.Group()
 scenePart.name=id
 const moved=fixed && (body?.bedMoved||spec.bedMoved)
 const pose=!study && after && !fixed && posed[id]
 const origin=pose?.centre||moved?.centre||moved?.origin||body?.centre||spec.origin
 if(!study) scenePart.position.set(...origin)
 scenePart.rotation.set(0,rad(study?0:moved?.yawDegrees||body?.yawDegrees||spec.yawDegrees||0),rad(pose?.roll||0))
 for(const part of spec.parts){
   if(part.show==='occupied' && !occupied.has(spec.zone) || !study && occupied.has(part.hideWhenOccupied))continue
   const active=moved && part.bedMoved?{...part,...part.bedMoved}:part
   const state=after && active.settled?{...active,...active.settled}:active
   const p=occupied.has(spec.zone)?{...state,...state.occupied}:state
   const variant=query.has("alt") && spec.alternativeColours?.[p.name]
   const mesh=new T.Mesh(cube,materials[variant||p.colour])
   mesh.scale.set(...p.size)
   mesh.userData.bevel=p.bevel??(spec.boardEdges?Math.min(art.boardBevel,Math.min(...p.size)*.2):0)
   if(mesh.userData.bevel)mesh.geometry=cutBox(mesh,1)
   mesh.position.set(...p.offset)
   mesh.rotation.set(rad(p.rotateX||0),rad(p.rotateY||0),rad(p.rotateZ||0))
   mesh.castShadow=p.size[1]>.012 && !['window','back'].includes(id)
   mesh.receiveShadow=true
   scenePart.add(mesh)
 }
 return scenePart
}
// Keep the local box extents. Cut back just the outside edges, leaving
// interior face vertices available for contact shading.
function cutBox(mesh,resolution){
 const b=mesh.userData.bevel||0
 const size=mesh.scale.toArray()
 const flat=size.map(v=>Math.max(1,Math.min(140,Math.ceil((v-2*b)*resolution))))
 const seg=flat.map(n=>n+(b?2:0))
 const g=new T.BoxGeometry(1,1,1,...seg)
 if(!b)return g
 const {position,normal}=g.attributes
 const dir=new T.Vector3(),base=new T.Vector3()
 for(let i=0;i<position.count;i++){
   for(let j=0;j<3;j++){
     const k=Math.round((position.getComponent(i,j)+.5)*seg[j])-1
     const t=T.MathUtils.clamp(k,0,flat[j])
     base.setComponent(j,(t/flat[j]-.5)*(size[j]-2*b))
     dir.setComponent(j,k-t)
   }
   dir.normalize()
   base.addScaledVector(dir,b).divide(mesh.scale)
   position.setXYZ(i,base.x,base.y,base.z)
   dir.multiply(mesh.scale).normalize()
   normal.setXYZ(i,dir.x,dir.y,dir.z)
 }
 // Flat facets keep the larger cuts on the figure visible.
 if(b>art.boardBevel){
   const faces=g.toNonIndexed()
   faces.computeVertexNormals()
   g.dispose()
   return faces
 }
 return g
}
function frame(scene,camera,w,h,extent,n,study=false){
 gl.setSize(w,h,false)
 const sun=new T.DirectionalLight(0xffffff,2.55)
 sun.castShadow=true
 sun.shadow.mapSize.setScalar(study?1024:2048)
 Object.assign(sun.shadow.camera,{near:1,far:24,left:-extent,right:extent,bottom:-extent,top:extent})
 sun.shadow.camera.updateProjectionMatrix()
 sun.shadow.bias=-.000045
 sun.shadow.normalBias=.001
 sun.shadow.radius=1.6
 const fill = new T.DirectionalLight(0xffffff,.43)
 fill.position.set(-3,2,4)
 scene.add(sun,fill,new T.HemisphereLight(0xffffff,0xffffff,1.21))
 const result=document.createElement('canvas')
 result.width=w;result.height=h
 const dest=result.getContext('2d')
 // Average deterministic light samples in floating point for soft contact shadows.
 const sum=new Float32Array(w*h*4)
 for(let i=0;i<n;i++){
   const a=i*2.39996, r=Math.sqrt((i+.5)/n)
   sun.position.set(-.16+1.08*r*Math.cos(a),1,.57+1.08*r*Math.sin(a)).normalize().multiplyScalar(12)
   if(n>=10)camera.setViewOffset(w,h,((i+.5)*.754877666)%1-.5,((i+.5)*.569840296)%1-.5,w,h)
   gl.render(scene,camera)
   dest.clearRect(0,0,w,h)
   dest.drawImage(gl.domElement,0,0)
   const img=dest.getImageData(0,0,w,h)
   for(let j=0;j<sum.length;j++)sum[j]+=img.data[j]
   if(i===n-1){
     for(let j=0;j<sum.length;j++)img.data[j]=sum[j]/n
     dest.putImageData(img,0,0)
   }
 }
 sun.shadow.dispose()
 return result
}
// Bake neutral contact shading on the same planar faces. No added silhouettes.
function shadeJoints(scene) {
 const boxes=[]
 scene.updateMatrixWorld()
 scene.traverse(m=>{
   if(m.isMesh && m.scale.y>.025 && m.scale.x<5){
     const size=m.scale
     boxes.push({group:m.parent,box:new T.Box3().setFromObject(m),owner:m,
       weight:Math.min(1,Math.sqrt(size.x*size.z+size.y*Math.max(size.x,size.z))*1.65)})
   }
 })
 const local=new T.Vector3(), normal=new T.Vector3(), delta=new T.Vector3()
 const basis=new T.Matrix3()
 scene.traverse(mesh=>{
   if(!mesh.isMesh || mesh.material===materials.tape || mesh.material===materials.ink)return
   const underCase=['rug','floor'].includes(mesh.parent.name) && after && !fixed
   const bounds=new T.Box3().setFromObject(mesh).expandByScalar(underCase?.94:.32)
   const close=boxes.filter(b=>b.owner!==mesh&&bounds.intersectsBox(b.box))
   if(!close.length)return
   const resolution=mesh.scale.x>5?1:29
   const geo=cutBox(mesh,resolution)
   const {position,normal:norm}=geo.attributes
   const tint=new Float32Array(position.count*3)
   basis.getNormalMatrix(mesh.matrixWorld)
   for(let i=0;i<position.count;i++){
     local.fromBufferAttribute(position,i).applyMatrix4(mesh.matrixWorld)
     normal.fromBufferAttribute(norm,i).applyMatrix3(basis).normalize()
     local.addScaledVector(normal,.006)
     let dark=0
     for(const b of close){
       b.box.clampPoint(local,delta).sub(local)
       if(delta.dot(normal)<-.002)continue
       const d=delta.length()
       if(underCase && b.group.name==='cupboard' && normal.y>.9){
         const across=Math.hypot(delta.x,delta.z)
         dark=Math.max(dark,.55*b.weight*Math.max(0,1-d/.94)*Math.exp(-across*across/.064))
       }
       const range=b.group.name==='window' || b.group.name==='door'?.11:.32
       if(d<range)dark=Math.max(dark,b.weight*Math.pow(1-d/range,3))
     }
     tint.fill(1-dark*.61,i*3,i*3+3)
   }
   geo.setAttribute('color',new T.BufferAttribute(tint,3))
   mesh.geometry=geo
   mesh.material=mesh.material.clone()
   mesh.material.vertexColors=true
 })
}
function room(){
 const scene=new T.Scene()
 scene.background=new T.Color(palette.table)
 for(const [id,spec] of Object.entries({...art.fittings,...art.bodies})){
   if(spec.show==='table'?inside:spec.show&&!fixed)continue
   scene.add(groupFor(id))
 }
 const ground=new T.Mesh(cube,new T.ShadowMaterial({opacity:.3}))
 ground.scale.set(100,.08,100);ground.position.y=-.12;ground.receiveShadow=true
 scene.add(ground)
 shadeJoints(scene)
 const camera=new T.PerspectiveCamera(inside?(low?48:63):distanceCheck?49:41,16/9,.055,120)
 if(inside){
   const eye=layout.personFloorPosition.map((p,i)=>p+layout.figureEyeOffset[i])
   if(!low)eye[1]=1.6
   camera.position.set(...eye)
   camera.lookAt(...layout.lifeSizeAim)
 }else{
   camera.position.set(2.57,3.24,5.56)
   if(distanceCheck)camera.position.set(-1.3,2.78,Math.sqrt(36-1.3**2-2.78**2))
   camera.lookAt(0,.568,0)
 }
 ctx.drawImage(frame(scene,camera,canvas.width,canvas.height,4.6,samples),0,0)
}
async function grid(){
 await Promise.all([document.fonts.load('800 48px "Baloo 2"'),document.fonts.load('24px "Atkinson Hyperlegible"')])
 ctx.fillStyle=palette.paper;ctx.fillRect(0,0,canvas.width,canvas.height)
 const cells=[
   ['shelf','Bookshelf',[-1,.48,.65]],['cupboard','Cupboard',[1,.4,.62]],['bed','Bed',[-.48,.73,1]],['desk','Desk',[.61,.49,1]],['lamp','Floor lamp',[.6,.33,1]],
   ['person','Person under the desk',[1,.31,.88]],['door swing','Door and swing',[.46,.42,1]],['window','Window',[.38,.24,1]],['rug','Rug',[.3,.8,1]],['floor back left right','Cutaway room',[-.45,.56,1]],
   ['shelfStrap','Shelf strap',[-1,.65,.62]],['cupboardStrap','Cupboard strap',[1,.65,.62]],['sleep','Bed area',[.22,1,1]],['shelter','Desk area',[.22,1,1]],['wayOut','Way out',[.22,1,1]],
   ['floor','Floor',[.42,.64,1]],['back','Back wall',[.5,.36,1]],['left','Left wall',[1,.43,.59]],['right','Right wall',[-1,.43,.59]],['bedMove','Moved bed',[.23,1,1]]
 ]
 ctx.fillStyle=palette.ink;ctx.font='800 60px "Baloo 2"'
 ctx.fillText('Shake the house',64,86)
 ctx.font='30px "Atkinson Hyperlegible"'
 ctx.fillText('The books and box move with the shelf. Each piece is shown at its own scale.',661,80)
 for(const [i,[ids,title,dir]] of cells.entries()){
   const x=50+i%5*460,y=137+Math.floor(i/5)*520
   const scene=new T.Scene(), holder=new T.Group()
   for(const id of ids.split(' '))holder.add(groupFor(id,!ids.includes(' ')))
   const bounds=new T.Box3().setFromObject(holder)
   holder.position.sub(bounds.getCenter(new T.Vector3()))
   scene.add(holder)
   const cam=new T.OrthographicCamera(-1,1,1,-1,.01,30)
   cam.position.set(...dir).normalize().multiplyScalar(9);cam.lookAt(0,0,0);cam.updateMatrixWorld()
   holder.updateMatrixWorld()
   const screen=new T.Box3()
   holder.traverse(o=>{if(o.isMesh)screen.union(new T.Box3(new T.Vector3(-.5,-.5,-.5),new T.Vector3(.5,.5,.5)).applyMatrix4(new T.Matrix4().multiplyMatrices(cam.matrixWorldInverse,o.matrixWorld)))})
   const size=screen.getSize(new T.Vector3())
   cam.zoom=1.82/Math.max(size.x,size.y);cam.updateProjectionMatrix()
   ctx.fillStyle=palette.board;ctx.fillRect(x,y,418,2)
   ctx.drawImage(frame(scene,cam,398,398,Math.max(.45,size.length()),Math.min(6,samples),true),x+10,y+14)
   ctx.fillStyle=palette.ink;ctx.font='800 35px "Baloo 2"';ctx.fillText(title,x,y+455)
   ctx.font='23px "Atkinson Hyperlegible"'
   ctx.fillText(['Open back','Two pulls','Folded blanket','Single drawer','Pull chain','Hands over head','Handle on the left','Roller blind','Bound edges','Open front','Wall to top rail','Wall to top rail','The cupboard fell on the bed.','The desk area stayed clear.','The shelf blocked the door.','Joints and exposed edge','Opening for the door','High behind the cupboard','High behind the shelf','The bed clears the cupboard’s path.'][i],x,y+487)
 }
}
if(pieces)await grid()
else {
 room()
 if(distanceCheck){
   const small=document.createElement('canvas')
   small.width=640;small.height=360
   const pen=small.getContext('2d')
   pen.imageSmoothingQuality='high'
   pen.drawImage(canvas,0,0,640,360)
   canvas.width=640;canvas.height=360
   ctx.drawImage(small,0,0)
 }
}
window.ready=true
