import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import * as daily from './everyday.mjs'
import {parseSnapshot,exposures,init,handle,krakenBalances,comparisons} from './finance.mjs'
import {createHmac,generateKeyPairSync,verify} from 'node:crypto'
import {exchangesFor,readBalances} from './finance-connectors.mjs'
import {historicalRisk} from './finance-records.mjs'

function fail(status,message){throw Object.assign(Error(message),{status})}
test('connectors restrict access to owners, sign only balance requests and count locked balances',async t=>{
  const env={BINANCE_API_KEY:'k',BINANCE_API_SECRET:'s',BINANCE_OWNER_WALLET:'a',
    OKX_API_KEY:'k',OKX_API_SECRET:'s',OKX_PASSPHRASE:'p',OKX_OWNER_WALLET:'b'}
  assert.deepEqual(exchangesFor('a',env),['Binance'])
  assert.deepEqual(exchangesFor('b',env),['OKX'])
  assert.deepEqual(exchangesFor('',env),[])
  let calls=0
  t.mock.method(globalThis,'fetch',async(url,o)=>{
    calls++
    assert.equal(o.method,'GET')
    assert.equal(o.redirect,'error')
    if(url==='https://www.okx.com/api/v5/account/balance'){
      const h=o.headers
      const input=h['OK-ACCESS-TIMESTAMP']+'GET/api/v5/account/balance'
      assert.equal(h['OK-ACCESS-PASSPHRASE'],'p')
      assert.equal(h['OK-ACCESS-SIGN'],createHmac('sha256','s').update(input).digest('base64'))
      return Response.json({code:'0',data:[{details:[{ccy:'OTHER',cashBal:'-9'}]}]})
    }
    const [prefix,signature]=url.split('&signature=')
    assert.ok(prefix.startsWith('https://api.binance.com/api/v3/account?omitZeroBalances=true&timestamp='))
    assert.equal(signature,createHmac('sha256','s').update(prefix.split('?')[1]).digest('hex'))
    assert.equal(o.headers['X-MBX-APIKEY'],'k')
    return Response.json({balances:[{asset:'SOL',free:'2',locked:'1'}]})
  })
  await assert.rejects(readBalances('OKX','a',env),/Unauthorized/)
  await assert.rejects(readBalances('Binance','b',env),/Unauthorized/)
  assert.equal(calls,0)
  assert.deepEqual(await readBalances('Binance','a',env),[{code:'SOL',quantity:3,id:'solana'}])
  assert.deepEqual(await readBalances('OKX','b',env),[{code:'OTHER',quantity:-9,id:null}])
})
test('Coinbase creates signed JWTs and reads all pages',async t=>{
  const {privateKey,publicKey}=generateKeyPairSync('ec',{namedCurve:'P-256'})
  const env={COINBASE_API_KEY:'example',COINBASE_OWNER_WALLET:'a',
    COINBASE_API_SECRET:privateKey.export({format:'pem',type:'pkcs8'}).toString().replaceAll('\n','\\n')}
  let page=0
  t.mock.method(globalThis,'fetch',async(url,o)=>{
    assert.equal(url,'https://api.coinbase.com/api/v3/brokerage/accounts?limit=250'+(page?'&cursor=more':''))
    assert.equal(o.method,'GET')
    const [h,b,s]=o.headers.Authorization.slice(7).split('.')
    assert.ok(verify('sha256',Buffer.from(h+'.'+b),{key:publicKey,dsaEncoding:'ieee-p1363'},Buffer.from(s,'base64url')))
    assert.equal(JSON.parse(Buffer.from(b,'base64url')).uri,'GET api.coinbase.com/api/v3/brokerage/accounts')
    return Response.json({accounts:[{currency:'BTC',available_balance:{value:'1'},hold:{value:'2'}}],
      has_next:page++===0,cursor:'more'})
  })
  assert.deepEqual(await readBalances('Coinbase','a',env),[{code:'BTC',quantity:6,id:'bitcoin'}])
  assert.equal(page,2)
})
test('ledger respects ownership, UTC years, CSV quoting, unpriced earnings and removal scope',async t=>{
  const c={...state(t),path:'/finance/records',q:{year:2024}}
  const entry={kind:'Yield',day:'2024-02-29',asset:'SOL',amount:'0.007',usd:'10.4',source:'=1+2',reference:'a,"b'}
  const add=body=>handle({...c,method:'POST',body})
  await add(entry)
  await add({...entry,usd:''})
  await add({...entry,kind:'Buy'})
  await add({...entry,day:'2023-12-31'})
  await assert.rejects(add({...entry,day:'2023-02-29'}),{status:400})
  await assert.rejects(add({...entry,amount:'-0.1'}),{status:400})
  const r=await handle(c)
  assert.equal(r.rows.length,3)
  assert.equal(r.gross,10.4)
  assert.equal(r.unpriced,1)
  assert.equal(r.monthly[1].count,2)
  assert.equal((await handle({...c,wallet:'a'})).rows.length,0)
  const report=await handle({...c,q:{year:2024,export:'csv'}})
  assert.equal(report.manual,3)
  assert.match(report.csv,/"'=1\+2","a,""b"/)
  const remove={remove:r.rows[0].id}
  await assert.rejects(handle({...c,device:'two',method:'POST',body:remove}),{status:404})
  await add(remove)
  assert.equal((await handle(c)).rows.length,2)
})
test('indexed swap export requires signed address, covers UTC year and deduplicates pages',async t=>{
  const windows=[]
  const c={...state(t),path:'/finance/records',q:{year:2024,export:'csv',wallet:'true'},
    cg:async(path,q)=>{
      assert.equal(path,'/onchain/networks/solana/wallets/a/trades')
      assert.ok(q.to-q.from<30*86400)
      if(!q.cursor)windows.push(q)
      const attributes={block_timestamp:'2024-01-01T12:00:00Z',from_token_address:'one',from_token_amount:'1',
        to_token_address:'two',to_token_amount:'2',tx_hash:'sample'}
      return {data:[{id:'id',attributes}],meta:{next_cursor:q.cursor?null:'two'}}
    }}
  await assert.rejects(handle(c),{status:403})
  const r=await handle({...c,wallet:'a'})
  assert.equal(windows.length,13)
  assert.equal(windows[0].from,Date.UTC(2024,0,1)/1000)
  assert.equal(windows.at(-1).to,Date.UTC(2025,0,1)/1000-1)
  assert.equal(r.trades,1)
  assert.match(r.csv,/"Swap","one","1","two","2"/)
  await assert.rejects(handle({...c,wallet:'a',cg:async()=>({data:[],meta:{next_cursor:'same'}})}),{status:502})
})
test('historical risk excludes missing assets, uses current weights and keeps cash flat',async()=>{
  const today=Math.floor(Date.now()/86400000)
  const prices=Array.from({length:91},(_,i)=>[(today-91+i)*86400000,i===90?60:100])
  const report=exposures(['coin','cash','token'].map(type=>({asset:{id:'asset',symbol:type,type},valueUsd:20})))
  const r=await historicalRisk(report,async()=>({prices}))
  assert.equal(r.coverage,2/3)
  assert.equal(r.days,90)
  assert.equal(r.worst,-.2)
  assert.ok(r.volatility>0)
  assert.equal(r.var95,0)
  assert.equal(r.tail95,.04)
  assert.equal((await historicalRisk(report,async()=>({prices:prices.slice(0,18)}))).volatility,undefined)
})
test('higher yield suggestions exclude lower base APYs, low liquidity and token lookalikes',()=>{
  const p={pool:'a',chain:'Solana',exposure:'single',ilRisk:'no',underlyingTokens:['mint'],apyMean30d:4,apyBase:3,tvlUsd:2000000}
  const good={...p,pool:'b',apyMean30d:5}
  const alternatives=[{tvlUsd:1},{outlier:true},{apyBase:2},{underlyingTokens:['other']},{chain:'X'},{apyMean30d:3}]
  assert.deepEqual(comparisons([good,...alternatives.map(o=>({...good,...o}))],p),[good])
})
function state(t){
  const db=new DatabaseSync(':memory:')
  t.after(()=>db.close())
  daily.init(db)
  init(db)
  return {db,fail,device:'one',wallet:'',method:'GET',q:{},body:{},path:'/finance',
    price:async()=>({usd:2}),
    cg:async()=>[{id:'solana',symbol:'sol',name:'Solana',current_price:2}]}
}
test('snapshot accepts CoinGecko IDs and rejects malformed rows or duplicates',()=>{
  assert.equal(parseSnapshot('id,quantity\nsolana,2.5\nusd-coin,1',fail)[0].quantity,2.5)
  for(const input of ['eth,-1','solana,2\nSolana,3','a,1e999','coin,0','one,2,3','bitcoin','id,quantity','./bad,5'])
    assert.throws(()=>parseSnapshot(input,fail),{status:400})
})
test('concentration groups matching IDs, separates contracts, excludes unpriced amounts',()=>{
  const sol={id:'solana',type:'coin',symbol:'SOL'}
  const other={type:'token',symbol:'SOL',network:'solana',address:'other'}
  const report=exposures([{asset:sol,valueUsd:8},{asset:sol,valueUsd:12},
    {asset:other,valueUsd:5},{asset:sol,valueUsd:null},{asset:sol,valueUsd:-2}])
  assert.equal(report.rows.length,2)
  assert.equal(report.total,25)
  assert.equal(report.hhi,6800)
  assert.equal(report.excluded,2)
  assert.equal(report.rows[0].weight,.8)
})
test('snapshot keeps unpriced holdings and is scoped to installation',async t=>{
  const c=state(t)
  const post={...c,method:'POST',body:{venue:'CSV',csv:'solana,3\nunknown,1\nusd,12'}}
  await handle(post)
  const report=await handle(c)
  assert.equal(report.total,18)
  assert.equal(report.excluded,1)
  assert.equal((await handle({...c,device:'other'})).total,0)
  await handle({...post,body:{venue:'CSV',csv:'solana,4'}})
  assert.equal((await handle(c)).total,8)
  await handle({...post,body:{venue:'CSV',remove:true}})
  assert.equal((await handle(c)).total,0)
})
test('Kraken read is signed, limited to balances, and never uses a user-provided URL',async t=>{
  t.mock.method(globalThis,'fetch',async(url,opts)=>{
    assert.equal(url,'https://api.kraken.com/0/private/Balance')
    assert.equal(opts.redirect,'error')
    assert.ok(opts.headers['API-Sign'])
    assert.ok(Number.isSafeInteger(JSON.parse(opts.body).nonce))
    return Response.json({error:[],result:{XXBT:'0.5','SOL.F':'8',mystery:'3',USDT:'0'}})
  })
  const rows=await krakenBalances('test-key',Buffer.from('test').toString('base64'))
  assert.deepEqual(rows.map(x=>x.id),['bitcoin','solana',null])
})
test('Kraken snapshots require matching authenticated owner, no body override',async t=>{
  const c=state(t)
  t.mock.method(globalThis,'fetch',async()=>{throw Error('Unexpected network request')})
  await assert.rejects(handle({...c,method:'POST',body:{venue:'Kraken',wallet:'untrusted'}}),{status:403})
})
test('pool data is filtered and saved per installation',async t=>{
  const c={...state(t),path:'/finance/yields'}
  const pool='0e7d0722-9054-4907-8593-567b353c0900'
  const base={pool,symbol:'JITOSOL',project:'jito',chain:'Solana',apy:4.5,tvlUsd:10}
  t.mock.method(globalThis,'fetch',async()=>Response.json({data:[base,
    ...Array.from({length:65},(_,i)=>({...base,pool:'base'+i,chain:'Base'})),
    {...base,pool:'none',apy:null}]}))
  assert.equal((await handle(c)).items.length,1)
  assert.equal((await handle({...c,q:{scope:'all'}})).items.length,60)
  assert.equal((await handle({...c,q:{scope:'all',page:'2'}})).items.length,6)
  await handle({...c,method:'POST',body:{pool,saved:true}})
  assert.equal((await handle({...c,q:{scope:'saved'}})).items[0].saved,true)
  assert.equal((await handle({...c,device:'other',q:{scope:'saved'}})).items.length,0)
})
