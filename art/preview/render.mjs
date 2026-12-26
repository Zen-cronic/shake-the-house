import {createRequire} from 'node:module'
import {readFileSync, writeFileSync, mkdirSync, existsSync, readdirSync} from 'node:fs'
import {resolve, join} from 'node:path'
import {fileURLToPath} from 'node:url'
import {homedir} from 'node:os'
const here=fileURLToPath(new URL('.',import.meta.url))
const root=resolve(here,'../..'), out=join(root,'design-out'), deps=join(out,'runtime/node_modules')
const art=join(root,'art')
const tmp=join(out,'runtime/tmp')
mkdirSync(tmp,{recursive:true})
process.env.TMPDIR=tmp
const require=createRequire(import.meta.url)
function playwright(){
 try{return require('playwright')}catch{
   const cache=join(homedir(),'.npm/_npx')
   for(const id of readdirSync(cache).sort()){
     const file=join(cache,id,'node_modules/playwright')
     if(existsSync(join(file,'index.js')) && existsSync(require(file).chromium.executablePath()))return require(file)
   }
   throw Error('Set NODE_PATH to the directory containing the installed Playwright package')
 }
}
const routes = {
 '/':join(here,'index.html'),'/scene.mjs':join(here,'scene.mjs'),
 '/title.woff2':join(deps,'@fontsource/baloo-2/files/baloo-2-latin-800-normal.woff2'),
 '/label.woff2':join(deps,'@fontsource/atkinson-hyperlegible/files/atkinson-hyperlegible-latin-400-normal.woff2'),
 '/three.module.js':join(deps,'three/build/three.module.js'),'/three.core.js':join(deps,'three/build/three.core.js')
}
for(const name of ['tokens.json','bodies.json','room-art.json','mark.svg'])routes['/'+name]=join(art,name)
const browser=await playwright().chromium.launch({args:['--enable-unsafe-swiftshader']})
const base='http://127.0.0.1:4774'
const quick=process.argv.includes('--quick')
const samples=quick?3:36
const shots=['table-before','table-after-no-fixes','table-after-all-fixes','inside-before','inside-after-no-fixes','inside-low-after-no-fixes','pieces']
const tasks=[...['before','after-no-fixes','after-all-fixes'].map(id=>['distance-'+id,'distance-'+id,1]),["options-person-2","table-before",1],...[1,2,3].map(i=>['options-palette-'+i,'table-before',i]),...shots.map(id=>['final-'+id,id,1])]
try{
 const page=await browser.newPage()
 page.on('pageerror',e=>console.error(e))
 page.on('console',m=>{if(m.type()==='error')console.error(m.text())})
 await page.route('**/*',r=>{
   const url=new URL(r.request().url())
   const path=routes[url.pathname]
   if(url.origin!==base||!path)return r.abort()
   return r.fulfill({path,...path.endsWith('.mjs')?{contentType:'text/javascript'}:{}})
 })
 for(const [name,view,palette] of tasks){
   if(process.argv.includes('--sheets'))break
   if(process.argv.includes('--proof')&&!['distance-before','options-palette-1','final-table-after-no-fixes','final-inside-after-no-fixes','final-pieces'].includes(name))continue
   if(process.argv.includes('--details')&&!view.startsWith('distance')&&view!=='pieces')continue
   if(name==='final-table-before'){
     writeFileSync(join(out,name+'.png'),readFileSync(join(out,'options-palette-1.png')))
     continue
   }
   await page.goto(base+'/?'+new URLSearchParams({view,palette,samples,...name==='options-person-2'?{alt:1}:{}}))
   await page.waitForFunction(()=>window.ready,null,{timeout:120000})
   const data=await page.locator('canvas').evaluate(c=>c.toDataURL().split(',')[1])
   writeFileSync(join(out,name+'.png'),Buffer.from(data,'base64'))
   console.log(name)
 }
 if(!quick && !process.argv.includes('--rooms')){
   const {sheets}=await import('./sheets.mjs')
   await sheets({page,base,out,art,root,routes})
 }
}finally{await browser.close()}
