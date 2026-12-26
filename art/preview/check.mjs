import {readFileSync} from 'node:fs'
import assert from 'node:assert/strict'
const read = name=>readFileSync(new URL('../'+name,import.meta.url),'utf8')
const {items,figureTarget}=JSON.parse(read('bodies.json'))
const {bodies,fittings}=JSON.parse(read('room-art.json'))
const {options}=JSON.parse(read('tokens.json'))
const svg=read('mark.svg')
for(const name of ['ink','tape'])assert(svg.includes(options[0].hex[name]))
assert.deepEqual(Object.keys(items),Object.keys(bodies))
let count=0
for(const [id,group] of Object.entries({...bodies,...fittings})){
  const parts=group.parts
  assert(parts.length>=4 && parts.length<=14,id)
  const target=items[id]||id==='person'&&figureTarget
  let max=0
  for(const part of parts){
    if(part.bevel!==undefined)assert(part.bevel>=0 && 2*part.bevel<=Math.min(...part.size),part.name)
    const colours=[part.colour,part.occupied?.colour,part.bedMoved?.occupied?.colour,group.alternativeColours?.[part.name]]
    for(const colour of colours.filter(Boolean)){
      for(const opt of options)assert(opt.hex[colour],colour)
      assert(group.tokens.includes(colour),id+' missing '+colour)
    }
    for(const p of [part,part.settled,part.bedMoved,part.bedMoved?.settled].filter(Boolean)){
      if(p.size)assert(p.size.length===3 && p.size.every(v=>v>0))
      if(p.offset)assert(p.offset.length===3 && p.offset.every(Number.isFinite))
    }
    if(!target)continue
    for(let i=0;i<8;i++){
      const v=part.size.map((size,k)=>size*((i>>k&1)-.5))
      for(const [key,u,w] of [['rotateZ',0,1],['rotateY',2,0],['rotateX',1,2]]){
        const a=(part[key]||0)*Math.PI/180,c=Math.cos(a),s=Math.sin(a)
        ;[v[u],v[w]]=[c*v[u]-s*v[w],s*v[u]+c*v[w]]
      }
      const over=v.map((n,k)=>Math.max(0,Math.abs(n+part.offset[k]-(id==='person'?target.centre[k]:0))-target.size[k]/2))
      max=Math.max(max,Math.hypot(...over))
      assert(max<=.0100001,id+' '+part.name+' outside box')
    }
  }
  count+=parts.length
  console.log(id,parts.length,target?'max excess '+(max*1000).toFixed(2)+' mm':'')
}
console.log('Total definitions',count)
const words=read('panel-words.md')
const xml=readFileSync(new URL('../../app/src/main/res/values/strings.xml',import.meta.url),'utf8')
const strings=[...xml.matchAll(/<string name="(.*?)">(.*?)<\/string>/g)]
for(const [,key,original] of strings){
  const rows=words.split('\n').filter(r=>r.startsWith('| `'+key+'` |'))
  assert.equal(rows.length,1,key)
  const [,id,old,proposed]=rows[0].split('|').map(s=>s.trim())
  assert.equal(old,original,id)
  assert.deepEqual(proposed.match(/%\d\$[sd]/g),original.match(/%\d\$[sd]/g),key)
}
console.log('Verified',strings.length,'current strings and substitutions')
for(const g of [fittings.shelfStrap,fittings.cupboardStrap]){
  const body=items[g.target]
  for(const p of g.parts){
    const wall=p.name.includes('wall')||['lower bolt','upper bolt'].includes(p.name)
    for(let i=0;i<8;i++){
      const xyz=p.offset.map((v,k)=>v+g.origin[k]+p.size[k]*((i>>k&1)-.5))
      const gap=wall?Math.abs(Math.abs(xyz[0])-2):Math.hypot(...xyz.map((v,k)=>Math.max(0,Math.abs(v-body.centre[k])-body.size[k]/2)))
      assert(gap<=.0100001,g.target+' '+p.name+' gap '+gap)
    }
  }
}
console.log('Both straps within 10 mm of their respective mounting surfaces at rest')

for(const group of Object.values(fittings).filter(g=>g.zone)){
  for(const moved of group.bedMoved?[false,true]:[false]){
    const parts=group.parts.map(p=>moved?{...p,...p.bedMoved}:p)
    const lines=parts.filter(p=>!p.show)
    const stripes=parts.filter(p=>p.show==='occupied')
    assert.equal(lines.length,4)
    assert.equal(stripes.length,10)
    assert(lines.every(p=>p.colour==='tape' && p.occupied.colour==='ink'))
    assert(stripes.every(p=>p.colour==='paper'))
    for(const p of stripes){
      const a=p.rotateY*Math.PI/180
      for(const u of [-.5,.5])for(const v of [-.5,.5]){
        const x=p.offset[0]+u*p.size[0]*Math.cos(a)+v*p.size[2]*Math.sin(a)
        const z=p.offset[2]+v*p.size[2]*Math.cos(a)-u*p.size[0]*Math.sin(a)
        assert(lines.some(({settled:{offset,size}})=>Math.abs(x-offset[0])<=size[0]/2 && Math.abs(z-offset[2])<=size[2]/2),
          group.zone+' '+p.name+' runs past the band')
      }
    }
  }
}
assert(fittings.bedMove.parts.every(p=>p.hideWhenOccupied==='sleep'))
console.log('Verified clear and blocked colours and stripe placement including the moved bed')
