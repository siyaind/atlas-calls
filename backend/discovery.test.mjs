import test from 'node:test'
import assert from 'node:assert/strict'
import {parse,levels,answer} from './ask.mjs'
import {parseScreen,buildScreen,handle} from './discovery.mjs'
const catalog=[{id:'solana',name:'Solana',symbol:'sol'},{id:'sol-copy',name:'Sol Copy',symbol:'sol'},
 {id:'first',name:'Coin One',symbol:'zz'},{id:'second',name:'Coin Two',symbol:'zz'}]
const prompt='i want to buy sol can you tell me near price supports and resistence'
const points=[101,99,95,99,101,105,103,98,95.1,97,99,105.2,103,101,100]
const run=(body,cg)=>handle({path:'/discover',method:'POST',body,cg,ai(){throw Error('No AI calls allowed')}})

test('short, typo and long forms have the same read-only research intent',()=>{
 for(const input of [prompt,'buy SOL and support and resistence','SOL S/R','Solana levels']){
   const plan=parse(input,catalog)
   assert.equal(plan.asset.id,'solana')
   assert.equal(plan.intent,'chart_levels')
   assert.deepEqual(plan.fields,['support','resistance'])
 }
 assert.equal(parse(prompt,catalog).context,'buy')
 assert.equal(parse('sol support 30d',catalog).days,'30')
 assert.deepEqual(parse('sol resistance',catalog).fields,['resistance'])
})
test('ambiguous, unsupported, negated and trade-only prompts do not trigger trades or data guesses',()=>{
 assert.deepEqual(parse('zz support',catalog).choices,['first','second'])
 for(const input of ['support','buy sol','swap SOL resistance','sol support 4h','not sol resistance','SOL zz levels'])assert.ok(parse(input,catalog).ask)
})
test('repeated turns are separated, on the right side, and still intact',()=>{
 assert.equal(levels(points,100,'support').touches,2)
 assert.equal(levels(points,100,'resistance').high,105.2)
 assert.equal(levels([...points,92,100],100,'support'),null)
 assert.equal(levels(points.slice(0,6),100,'support'),null)
 assert.equal(levels(Array(24).fill(10),11,'support'),null)
 assert.equal(answer(parse(prompt,catalog),{price:100,points,times:[]}), 'Insufficient chart data.')
})
test('research uses only catalog and resolved coin chart, no generative calls',async()=>{
 const paths=[]
 const out=await run({mode:'ask',query:prompt},async (path,q)=>{
   paths.push(path)
   if(path==='/coins/list')return catalog
   if(path==='/coins/solana')return {...catalog[0],market_data:{current_price:{usd:100}}}
   if(path==='/coins/solana/market_chart')return {prices:points.map((p,i)=>[Date.now()-(points.length-i)*3600000,p])}
   throw Error('unexpected call')
 })
 assert.equal(paths.length,3)
 assert.match(out.text,/Possible support/)
 assert.match(out.text,/Possible resistance/)
 assert.equal(out.rows[0].asset.id,'solana')
})
test('email coin example becomes one precise Megafilter request',()=>{
 const r=buildScreen(parseScreen('coins market cap $1m to $50m volume above $1m up 5%'))
 assert.deepEqual(r,{path:'/coins/megafilter',query:{vs_currency:'usd',page:1,order:'volume_desc',
  market_cap_usd_min:1000000,market_cap_usd_max:50000000,volume_usd_min:1000000,
  price_change_percentage_min:5,price_change_percentage_duration:'24h'}})
 const ai=buildScreen(parseScreen('Which AI coins above $10 million market cap trade the most?'))
 assert.equal(ai.query.category,'artificial-intelligence')
 assert.equal(ai.query.market_cap_usd_min,1e7)
})
test('base pool screen requires known checks, both taxes and holders',()=>{
 const {path,query}=buildScreen(parseScreen('base pools volume >100k 100 holders tax under 5% no honeypots'))
 assert.equal(path,'/onchain/pools/megafilter')
 assert.equal(query.buy_tax_percentage_max,5)
 assert.equal(query.sell_tax_percentage_max,5)
 assert.equal(query.holder_count_min,100)
 assert.equal(query.h24_volume_usd_min,100000)
 assert.equal(query.include_unknown_honeypot_tokens,false)
 assert.equal(query.checks,'no_honeypot')
 assert.equal(query.networks,'base')
})
test('pool results keep the base contract, never the pool or quote token',async()=>{
 const out=await run({mode:'pools',page:2,sort:'newest',filters:{chain:'eth',tradesMin:'100'}},async(path,q)=>{
   assert.equal(q.page,2)
   assert.equal(q.tx_count_duration,'24h')
   assert.equal(q.sort,'pool_created_at_desc')
   return {included:[{type:'token',id:'base',attributes:{address:'contract',name:'Asset',symbol:'A'}}],
     data:[{attributes:{address:'pool'},relationships:{base_token:{data:{id:'base'}},network:{data:{id:'eth'}}}}]}
 })
 assert.equal(out.rows[0].asset.address,'contract')
 assert.equal(out.rows[0].pool,'pool')
 assert.equal(out.rows[0].price,null)
})
test('invalid or unsupported constraints fail closed',()=>{
 for(const filters of [{capMin:'2m',capMax:'1m'},{fdvMin:'-2'},{changeMin:'1%oops'},{category:'foo&key=1'},{volumeMin:'1,20'},{unknown:3}]){
   assert.throws(()=>buildScreen({mode:'coins',filters}),{status:400})
 }
 assert.throws(()=>buildScreen({mode:'pools',filters:{chain:'sol',noHoney:'yes'}}),{status:400})
 assert.throws(()=>parseScreen('coins volume above 10m except stablecoins'),{status:400})
 assert.throws(()=>buildScreen({mode:'coins',sort:'constructor'}),{status:400})
 assert.throws(()=>buildScreen({mode:'coins',page:0}),{status:400})
})
