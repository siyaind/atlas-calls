// Explicitly run on demand. Talks only to the local API and uses provider credits.
// No authentication, transaction signature, submission, or portfolio mutations.
import assert from 'node:assert/strict'
const sol={id:'solana',type:'coin',symbol:'SOL',name:'Solana'}
const btc={id:'bitcoin',type:'coin',symbol:'BTC',name:'Bitcoin'}
const headers={'x-atlas-device':'atlas-live-local-check-device','content-type':'application/json'}
const inputMint='So11111111111111111111111111111111111111112'
const outputMint='EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v'
const checks=[
 ['/health',null,x=>x.ok&&x.modules>=8&&x.build===2],
 ['/today',null,x=>x.coins.length&&x.cap>0],
 ['/search?q=SOL',null,x=>x.assets[0].id==='solana'],
 ['/research?type=coin&id=solana',null,x=>x.price>0&&x.points.length],
 ['/research?type=rwa&id=gold',null,x=>x.price>0],
 ['/research?type=token&network=solana&address='+outputMint,null,x=>x.price>0],
 ['/scan',{text:'$BTC and Solana with Nvidia TSLA'},x=>x.assets.some(a=>a.id==='bitcoin')&&x.assets.some(a=>a.id==='solana')],
 ['/portfolio/history?days=30'],
 ['/rwa/history?id=nvidia',null,x=>Array.isArray(x.correlations)],
 ['/swap/assets?q=SOL',null,x=>x.items.some(a=>a.mint===inputMint)],
 ['/personal',null,x=>Array.isArray(x.items)],
 ['/notices',{},x=>Array.isArray(x.events)],
 ['/orders'],
 ['/community/public'],
 ['/ticks?type=coin&id=solana',null,x=>x.price>0],
 ['/brief',{text:'Bitcoin and Ethereum both have active markets. Solana is an additional blockchain.'},x=>!!x.answer],
 ['/intelligence/pulse',{asset:sol},x=>x.price>0],
 ['/intelligence/whales',{asset:sol}],
 ['/finance/risk'],
 ['/markets'],['/watchlist'],['/alerts'],['/portfolio'],['/rwa'],['/rwa/compare?id=nvidia'],
 ['/rwa/exposure?id=nvidia'],['/finance'],['/finance/yields'],
 ['/intelligence/perps',{asset:sol},x=>x.interest>0],
 ['/intelligence/money',{asset:sol}],
 ['/calls/replay',{asset:btc,decision:'follow'},x=>x.call.status==='resolved'],
 ['/swap/quote',{inputMint,outputMint,amount:'0.1',slippageBps:50,adaptive:true},x=>x.routes.length&&x.fee==='0.0001'&&!x.transaction]
]
for(const [path,body,verify] of checks){
 try{
  const response=await fetch('http://127.0.0.1:8787'+path,{headers,method:body?'POST':'GET',body:body?JSON.stringify(body):undefined,signal:AbortSignal.timeout(45000)})
  assert.equal(response.status,200)
  const result=await response.json()
  assert.ok(verify?verify(result):Object.keys(result).length)
  console.log('PASS',path.split('?')[0],result.routes?.map(r=>r.provider).join(', ')||'')
 }catch(error){
  console.error('FAIL',path.split('?')[0],error.name,error.actual??'')
  process.exitCode=1
 }
}
