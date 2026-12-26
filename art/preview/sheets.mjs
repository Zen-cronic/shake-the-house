import {join,resolve} from 'node:path'
import {readFileSync,existsSync,readdirSync,writeFileSync} from 'node:fs'
import {execFileSync} from 'node:child_process'
import {homedir} from 'node:os'
import {pathToFileURL} from 'node:url'

export async function sheets({page,base,out,art,root,routes}){
 const tokens=JSON.parse(readFileSync(join(art,'tokens.json')))
 const svg=readFileSync(join(art,'mark.svg'),'utf8')
 const candidates=[process.env.ROOM_CAPTURES,join(root,'captures'),resolve(root,'../../shake-the-house/captures')]
 const source=candidates.find(p=>p&&existsSync(join(p,'work/t2-inside-after-stop-tap-16x9.png')))
 const shotIds=['table-before','table-after-no-fixes','table-after-all-fixes','inside-before','inside-after-no-fixes','inside-low-after-no-fixes']
 const captions=['Before the shake','After the shake without fixes','After all three fixes','Before the shake','After the shake without fixes','Under the desk after the shake']
 if(source){
   const folder=join(source,'packet-2')
   const originals=readdirSync(folder)
   for(const [i,num] of [10,12,16,null,13,13].entries()){
     routes['/current'+i]=num?join(folder,originals.find(name=>name.startsWith(num+'-')&&name.endsWith('-16x9.png'))):join(source,'work/t2-inside-after-stop-tap-16x9.png')
     routes['/proposal'+i]=join(out,'final-'+shotIds[i]+'.png')
   }
 }else console.warn('Set ROOM_CAPTURES to include comparison sheets.')
 // Measure the same area sample as the palette checker. Fall back to the browser if absent.
 const checker=join(homedir(),'.agents/skills/designer/scripts/art-palette.mjs')
 const {analyse,parseHex}=existsSync(checker)?await import(pathToFileURL(checker)):{}
 const metrics=[]
 for(const [i,opt] of [...tokens.options,tokens.options[0]].entries()){
   const file=join(out,i===3?'options-person-2.png':'options-palette-'+opt.id+'.png')
   routes['/colour'+i]=file
   if(analyse){
    const pixels=execFileSync('ffmpeg',['-v','error','-i',file,'-vf','scale=512:288:flags=area','-frames:v','1','-f','rawvideo','-pix_fmt','rgb24','-'])
    metrics.push(analyse(pixels,parseHex(Object.values(opt.hex).join(','))))
   }
 }
 await page.goto('about:blank')
 await page.route(base+'/sheets',r=>r.fulfill({contentType:'text/html',body:readFileSync(routes['/'],'utf8').replace(/<script.*<\/script>/,'')}))
 await page.goto(base+'/sheets')
 const images=await page.evaluate(async ({tokens,svg,metrics,hasSource,captions,shotIds})=>{
   const canvas=document.querySelector('canvas'),ctx=canvas.getContext('2d')
   const p=tokens.options[0].hex
   const output={}
   await Promise.all([document.fonts.load('800 48px "Baloo 2"'),document.fonts.load('26px "Atkinson Hyperlegible"')])
   function start(w,h){
     canvas.width=w;canvas.height=h
     ctx.fillStyle=p.paper;ctx.fillRect(0,0,w,h);ctx.fillStyle=p.ink
   }
   function label(str,x,y,size=27,bold=false){
     ctx.fillStyle=p.ink
     ctx.font=bold?'800 '+size+'px "Baloo 2"':size+'px "Atkinson Hyperlegible"'
     ctx.fillText(str,x,y)
   }
   function save(id){output[id]=canvas.toDataURL().split(',')[1]}
   async function img(src){
     const el=new Image();el.src=src;await el.decode();return el
   }
   if(hasSource)for(const [i,id] of shotIds.entries()){
     start(2600,868)
     for(const side of [0,1]){
       const x=side?1312:24
       label(side?'Proposed':'Today',x,61,44,true)
       label(side?captions[i]:i===3?'Room reset before the shake':captions[i],x+258,56,31)
       ctx.drawImage(await img('/'+(side?'proposal':'current')+i),x,85,1264,711)
     }
     label(i<3?'Table view':'Eye height 0.62 m',24,842)
     label(['Table view','Furniture posed by eye','Furniture posed with the lamp upright','Eye height 1.6 m','Eye height 1.6 m, furniture posed by eye','Eye height 0.62 m, furniture posed by eye'][i],1312,842)
     save('compare-'+id)
   }
   function colourShare(picture,i){
     if(metrics[i])return metrics[i].colourShare
     const sample=document.createElement('canvas')
     sample.width=512;sample.height=288
     const pen=sample.getContext('2d')
     pen.imageSmoothingQuality='high'
     pen.drawImage(picture,0,0,512,288)
     const data=pen.getImageData(0,0,512,288).data
     let count=0
     for(let j=0;j<data.length;j+=4){
       const max=Math.max(data[j],data[j+1],data[j+2]),d=max-Math.min(data[j],data[j+1],data[j+2])
       if(d>=30&&max>=60||d>=12&&max>=200)count++
     }
     return (count*100/(512*288)).toFixed(1)
   }
   start(3960,1610)
   for(const i of [0,1]){
     const x=40+1960*i, index=i?3:0
     const picture=await img('/colour'+index)
     ctx.drawImage(picture,x,40)
     ctx.drawImage(picture,688,625,268,201,x,1160,536,402)
     label(i?'2   Light hands':'1   Light head',x+615,1290,70,true)
     label(i?'White hands stand out against the sleeves.':'The pale head stands out between the arms.',x+615,1375,45)
     label('Colour covers '+colourShare(picture,index)+'% of the room view.',x+615,1482,40)
   }
   save('options-person')
   start(2400,720)
   for(const [i,opt] of tokens.options.entries()){
     const x=20+i*792
     const picture=await img('/colour'+i)
     ctx.drawImage(picture,x,20,776,436)
     label(opt.id+'   '+opt.name,x,514,36,true)
     const {floor,plaster,ink,tape}=opt.hex
     for(const [j,col] of [plaster,floor,ink,tape].entries()){
       ctx.fillStyle=col;ctx.fillRect(x+j*87,548,87,38)
     }
     label(tape,x+366,577)
     const share=colourShare(picture,i)
     label('Colour covers '+share+'% of this view.',x,640)
     label('Tape against the floor   '+opt.contrast.tapeOnFloor+' to 1',x,681)
   }
   save('options-palette')
   start(1024,506)
   label('Shake the house',44,65,38,true)
   const variants=[svg,svg.replace(/d="M0 [^"]+"/,'d="M0 6 8 0l8 6v10H0Zm2 1v1h12V7L8 2.6ZM2 10v4h4v-4Z"').replace('M10 10h6v6h-6z','M8 10h6v4H8z'),svg.replace(p.tape,p.ink)]
   for(const [i,size] of [16,32,48,128].entries()){
     const x=407+i*148
     label(size+' px',x-27,65,22)
     for(const [j,variant] of variants.entries()){
       const y=148+j*147
       if(!i)label(['1   Offset room','2   Enclosed room','1   Single ink'][j],44,y+11,31,true)
       if(i===3&&j===2)continue
       const cy=y
       const src=variant.replace('<svg ','<svg width="'+size+'" height="'+size+'" ')
       ctx.drawImage(await img('data:image/svg+xml;charset=utf-8,'+encodeURIComponent(src)),x-size/2,cy-size/2,size,size)
     }
   }
   save('mark')
   return output
 },{tokens,svg,metrics,hasSource:!!source,captions,shotIds})
 for(const [name,data] of Object.entries(images)){
    writeFileSync(join(out,name+'.png'),Buffer.from(data,'base64'))
    console.log(name)
 }
}
