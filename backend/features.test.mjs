import {semantic} from './semantic.mjs'
import {related} from './personal.mjs'
import {existsSync} from 'node:fs'
import test from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {settleDue,notices} from './tasks.mjs'
import {init} from './calls.mjs'
import {tick} from './stream.mjs'
import {articleText,extract,publicIPv4,fetchArticle,handle} from './articles.mjs'
import {fail} from './data.mjs'

test('background settlement scores due signed records at their target, never a later price',async t=>{
 const db=new DatabaseSync(':memory:')
 t.after(()=>db.close())
 init(db)
 const now=Date.now()
 const insert=db.prepare('INSERT INTO calls VALUES(?,?,?)')
 for(const delta of [-60000,60000]){
   const id=String(delta)
   insert.run(id,'test',JSON.stringify({id,asset:{type:'coin',id:'solana'},entryUsd:100,entrySolUsd:1,decision:'follow',dueAt:now+delta,status:'pending'}))
 }
 await settleDue({db,now:()=>now,price:async(a,at)=>({at,usd:110}),fail})
 const [due,other]=db.prepare('SELECT record FROM calls ORDER BY rowid').all().map(x=>JSON.parse(x.record))
 assert.equal(due.status,'resolved')
 assert.equal(due.correct,true)
 assert.equal(due.exitAt,now-60000)
 assert.equal(other.status,'pending')
})
test('the worker isolates devices, preserves events and tolerates one down feed',async t=>{
 const db=new DatabaseSync(':memory:')
 t.after(()=>db.close())
 const events=await notices({device:'a',db},[{checkWhales:async()=>[{title:'Trade',body:'BTC'}]},{checkPremiums:async()=>{throw Error()}}])
 assert.equal(events.events.length,1)
 assert.deepEqual((await notices({device:'b',db},[])).events,[])
 assert.deepEqual(events.missing,['rwa'])
 assert.deepEqual(await notices({device:'a',db},[]),{...events,missing:[]})
})
test('ticks must match the selected identifier and a positive quoted USD price',()=>{
 const asset={type:'coin',id:'bitcoin'}
 const data={c:'C1',p:1,t:50,vs:'usd',i:'bitcoin'}
 assert.equal(tick(asset,data).at,50000)
 assert.equal(tick(asset,{...data,i:'other'}),undefined)
 assert.equal(tick(asset,{...data,p:0}),undefined)
 assert.equal(tick({type:'token',network:'solana',address:'test'},{c:'G1',p:2,t:1,n:'solana',ta:'test'}).price,2)
})
test('public link scanner limits hosts and extracts article copy',async()=>{
 for(const a of ['127.0.0.1','10.0.0.1','192.168.1.1','169.254.169.254','::1','0.0.0.0','::ffff:127.0.0.1','100.64.1.1'])assert.equal(publicIPv4(a),false)
 for(const s of ['file:///data/test','http://example.com','https://127.0.0.1','https://user:pass@site.com','https://example.com:8888'])await assert.rejects(fetchArticle(s))
 const text=articleText('<nav>skip</nav><article>Bitcoin &amp; Solana both traded today.<script>skip</script></article>')
 assert.equal(text,'Bitcoin & Solana both traded today.')
 assert.match(extract(text,'Solana'),/Solana/)
 let sent=false
 const result=await handle({method:'POST',path:'/brief',body:{text},ai:async()=>{sent=true},fail})
 assert.equal(sent,false)
 assert.equal(result.mode,'Key passages')
})
test('local embeddings select a price passage for a natural-language question',{skip:!existsSync(new URL('./local/minilm/weights.onnx',import.meta.url))},async()=>{
 const lines=['The price of BTC has risen 15% in the last hour.','Gold reserves are distributed across many vaults.','The network introduces a new distributed consensus system.']
 assert.equal(await semantic('which token is moving higher?',lines,1),lines[0])
})
test('discovery requires aligned nonconstant price histories',()=>{
 const x=Array.from({length:90},(_,i)=>100+Math.sin(i))
 assert.ok(related(x,x)>.9999)
 assert.equal(related(x,x.slice(1)),null)
 assert.equal(related(x,x.map(()=>1)),null)
})
