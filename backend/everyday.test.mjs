import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { handle, init } from './everyday.mjs';

const sol = {id:'solana',symbol:'SOL',name:'Solana',type:'coin'};
const wallet = 'So11111111111111111111111111111111111111112';
const make = (t, dependencies={})=>{
  const db = new DatabaseSync(':memory:');
  init(db); init(db);
  t.after(()=>db.close());
  const fail = (status,message)=>{throw Object.assign(new Error(message),{status});};
  return (path,body,extra={})=>handle({
    path,method:body===undefined?'GET':'POST',device:'a',wallet:'',body:body??{},db,q:{},fail,
    cg:async()=>{throw new Error('offline');},price:async()=>({usd:100}),...dependencies,...extra
  });
};
test('portfolio cross-rates convert USD with fiat per BTC and tolerate missing exchange data',async t=>{
  let requests=0
  const rates={usd:{value:50000},inr:{value:4100000},eur:{value:45000},gbp:{value:40000}}
  const api=make(t,{cg:async path=>{
    if(path!=='/exchange_rates')throw Error('offline')
    requests++
    return {rates}
  }})
  const fetch=currency=>api('/portfolio',undefined,{q:{currency}})
  await fetch('EUR')
  await api('/portfolio/manual',{asset:sol,quantity:2})
  assert.equal((await fetch('USD')).conversion,undefined)
  assert.equal((await fetch('XYZ')).conversion,undefined)
  assert.equal(requests,0)
  for(const [currency,amount] of [['INR',16400],['EUR',180],['GBP',160]]){
    const before=Date.now()
    const d=await fetch(currency)
    assert.equal(d.totalUsd,200)
    assert.equal(d.conversion.amount,amount)
    assert.equal(d.conversion.currency,currency)
    assert.ok(d.conversion.fetchedAt>=before&&d.conversion.fetchedAt<=Date.now())
  }
  rates.usd.value=0
  assert.equal((await fetch('INR')).conversion,undefined)
  assert.equal((await api('/portfolio',undefined,{q:{currency:'EUR'},cg:async()=>{throw Error('offline')}})).totalUsd,200)
})
test('deduplicates identical rules even after a hit and preserves rearming across retries',async t=>{
  let usd=120
  const api=make(t,{price:async()=>({usd})})
  const request={asset:sol,direction:'above',target:100}
  const id=(await api('/alerts',request)).rules[0].id
  assert.equal((await api('/alerts/evaluate',{})).events.length,1)
  const retry=await api('/alerts',{...request,asset:{...sol,symbol:'sol'}})
  assert.equal(retry.rules.length,1)
  assert.equal(retry.rules[0].id,id)
  assert.equal((await api('/alerts/evaluate',{})).events.length,1)
  const other=(await api('/alerts',{...request,target:130})).rules[0].id
  await assert.rejects(api('/alerts',{...request,id:other}),/already exists/)
  usd=99;await api('/alerts/evaluate',{})
  usd=110;assert.equal((await api('/alerts/evaluate',{})).events.length,2)
})
test('independent manual and watchlist mutations are scoped to a single device',async t=>{
  const api = make(t);
  await api('/watchlist',{asset:sol,watched:true});
  await api('/portfolio/manual',{asset:sol,quantity:0.5});
  await api('/watchlist',{asset:sol,watched:false});
  assert.equal((await api('/portfolio')).totalUsd,50);
  assert.deepEqual((await api('/portfolio',undefined,{device:'b'})).positions,[]);
  assert.equal((await api('/watchlist')).items.length,0);
  await api('/watchlist',{asset:sol,watched:true});
  await api('/portfolio/manual',{asset:sol,quantity:null});
  assert.equal((await api('/watchlist')).items[0].priceUsd,100);
  await assert.rejects(api('/portfolio/manual',{asset:sol,quantity:-1}),{status:400});
  await assert.rejects(api('/portfolio/manual',{asset:{...sol,id:'../other'},quantity:1}),{status:400});
});
test('wallet sync preserves null values and manually entered holdings',async t=>{
  const api=make(t,{cg:async(path,q)=>{
    assert.equal(path,'/onchain/wallets/'+wallet+'/balances');
    assert.equal(q.networks,'solana');
    return {data:{attributes:{total_holdings:2,balances:[
      {token_type:'native',balance_raw:'1500000000',decimals:9,price_usd:'100'},
      {token_type:'spl',symbol:'ABC',address:'mint',balance:'2',price_usd:null,value_usd:null}
    ]}}};
  }});
  await api('/portfolio/manual',{asset:sol,quantity:1});
  await api('/portfolio/wallet',{address:wallet});
  const data=await api('/portfolio');
  assert.equal(data.totalUsd,250);
  assert.equal(data.positions[1].quantity,1.5);
  assert.equal(data.unpriced,1);
  assert.equal(data.positions[2].valueUsd,null);
  await api('/portfolio/wallet',{address:''});
  assert.equal((await api('/portfolio')).positions.length,1);
  await assert.rejects(api('/portfolio/wallet',{address:'no'}),{status:400});
});
test('missing quotes never become zero or trigger a below alert',async t=>{
  const api=make(t,{price:async()=>({usd:null})});
  await api('/portfolio/manual',{asset:sol,quantity:1});
  assert.equal((await api('/portfolio')).totalUsd,null);
  await api('/alerts',{asset:sol,direction:'below',target:100});
  const result=await api('/alerts/evaluate',{});
  assert.equal(result.unavailable,1);
  assert.equal(result.events.length,0);
});
test('alerts fire once per crossing and honor edits, pausing and device boundaries',async t=>{
  let usd=100;
  const api=make(t,{price:async()=>({usd})});
  const check=()=>api('/alerts/evaluate',{});
  const {id}=(await api('/alerts',{asset:sol,direction:'above',target:110})).rules[0];
  assert.equal((await check()).events.length,0);
  usd=110;
  await Promise.all([check(),check()]);
  assert.equal((await check()).events.length,1);
  await api('/alerts',{id,active:false});
  usd=105;
  await check();
  usd=111;
  await api('/alerts',{id,active:true});
  assert.equal((await check()).events.length,1);
  usd=99;
  await check();
  usd=110;
  assert.equal((await check()).events.length,2);
  await api('/alerts',{id,direction:'below',target:120});
  assert.equal((await check()).events.length,3);
  await assert.rejects(api('/alerts',{id,remove:true},{device:'b'}),{status:404});
  assert.equal((await api('/alerts',undefined,{device:'b'})).rules.length,0);
  await api('/alerts',{id,remove:true});
  assert.equal((await api('/alerts')).rules.length,0);
});
test('market pagination, trending rows and validation',async t=>{
  const api=make(t,{cg:async(path,q)=>path==='/search/trending' ?
    {coins:[{item:{...sol,data:{price:'122.5',price_change_percentage_24h:{usd:3}}}}]}:
    [{...sol,current_price:q.page*10,price_change_percentage_24h:-2}]});
  assert.equal((await api('/markets',undefined,{q:{page:'2'}})).items[0].priceUsd,20);
  assert.equal((await api('/markets',undefined,{q:{view:'trending'}})).items[0].priceUsd,122.5);
  await assert.rejects(api('/markets',undefined,{q:{page:'NaN'}}),{status:400});
});
test('watchlist, alerts and manual holdings backfill missing logos and preserve provider wallet icons',async t=>{
  const logo='https://coin-images.coingecko.com/coins/images/4128/small/solana.png';
  const icon='https://assets.geckoterminal.com/lztstl4hsiurvhwj8dle33qm9r14';
  const api=make(t,{cg:async path=>path==='/coins/markets'?[{id:sol.id,image:logo}]:
    {data:{attributes:{total_holdings:1,balances:[
      {token_type:'spl',address:'mint',balance:1,symbol:'OTHER',image_url:icon}
    ]}}}});
  await api('/watchlist',{asset:sol,watched:true});
  await api('/portfolio/manual',{asset:sol,quantity:1});
  await api('/portfolio/wallet',{address:wallet});
  await api('/alerts',{asset:sol,direction:'below',target:100});
  assert.equal((await api('/watchlist')).items[0].asset.image,logo);
  assert.deepEqual((await api('/portfolio')).positions.map(p=>p.asset.image),[logo,icon]);
  assert.equal((await api('/alerts')).rules[0].asset.image,logo);
});
const evm='0x'+'a'.repeat(40);
test('change reconciles manual edits, state refreshes, removals and incomplete coverage',async t=>{
  let now=1000,usd=100;
  const api=make(t,{now:()=>now,price:async()=>({usd})});
  const set=quantity=>api('/portfolio/manual',{asset:sol,quantity});
  await set(2);
  assert.equal((await api('/portfolio')).change,undefined);
  now=2000;
  usd=null;
  assert.equal((await api('/portfolio')).change,undefined);
  now=3000;
  await set(3);
  usd=110;
  const {change}=await api('/portfolio');
  assert.equal(change.since,1000);
  assert.equal(change.marketUsd,20);
  assert.equal(change.balanceUsd,110);
  assert.equal(change.drivers[0].asset.id,'solana');
  assert.equal(change.drivers[0].marketUsd,20);
  now=4000;
  assert.deepEqual((await api('/portfolio')).change,change);
  assert.equal((await api('/portfolio',undefined,{device:'other'})).change,undefined);
  now=5000;
  await set(null);
  assert.deepEqual((await api('/portfolio')).change,{since:3000,marketUsd:0,balanceUsd:-330,drivers:[]});
  await set(1);
  assert.equal((await api('/portfolio')).change.balanceUsd,110);
});
test('wallet scope and missing wallet sync never generate artificial attribution',async t=>{
  let now=100,usd=100,online=true;
  const api=make(t,{now:()=>now,price:async()=>({usd}),cg:async path=>{
    if(!online || !path.includes('/balances'))throw Error('offline');
    return {data:{attributes:{total_holdings:1,balances:[
      {token_type:'native',balance:'3',price_usd:usd}
    ]}}};
  }});
  await api('/portfolio/manual',{asset:sol,quantity:2});
  await api('/portfolio');
  const scoped=()=>api('/portfolio',undefined,{wallet});
  now=200;
  assert.equal((await scoped()).change,undefined);
  online=false;
  now=300;
  assert.equal((await scoped()).change,undefined);
  online=true;usd=90;now=400;
  const {change}=await scoped();
  assert.equal(change.marketUsd,-50);
  assert.deepEqual(change.drivers.map(d=>d.marketUsd),[-50]);
  assert.equal(change.balanceUsd,0);
  assert.equal(change.since,200);
  assert.equal((await api('/portfolio')).change.marketUsd,-20);
});
test('single listed watchlist and RWA show daily move without a second coin',async t=>{
  const api=make(t,{cg:async path=>path==='/simple/price'?{solana:{usd:95,usd_24h_change:-5}}:
    path==='/rwas/gold'?{tokenized_market_data:{current_price:4000,price_change_percentage_24h:2}}:[]});
  await api('/watchlist',{asset:sol,watched:true});
  assert.equal((await api('/watchlist')).items[0].change24h,-5);
  await api('/watchlist',{asset:{id:'gold',symbol:'XAU',type:'rwa',name:'Gold'},watched:true});
  assert.equal((await api('/watchlist')).items[0].change24h,2);
});
test('multichain balances are fetched by network family and preserve token identities',async t=>{
  const queried=[];
  const api=make(t,{cg:async(path,{networks})=>{
    queried.push(...networks.split(','));
    const rows=networks==='solana'?[{token_type:'native',balance:'2',price_usd:100}]:
      networks.startsWith('eth,')?[
        {token_type:'native',network:'eth',name:'Ether',symbol:'ETH',coingecko_coin_id:'ethereum',balance:'1',price_usd:'3000'},
        {token_type:'erc20',network:'base',name:'Foo',symbol:'FOO',address:evm,value_usd:2},
        {token_type:'erc20',network:'eth',name:'Foo',symbol:'FOO',address:evm,value_usd:3}
      ]:[];
    assert.ok(path.includes(networks==='solana'?wallet:evm));
    return {data:{attributes:{total_holdings:rows.length,balances:rows}}};
  }});
  await api('/portfolio/wallet',{family:'evm',address:evm});
  await api('/portfolio/wallet',{address:wallet});
  const r=await api('/portfolio');
  assert.equal(new Set(queried).size,17);
  assert.equal(r.totalUsd,3205);
  assert.equal(r.positions[1].asset.id,'ethereum');
  assert.equal(r.positions[2].asset.network,'base');
  assert.equal(r.positions[3].asset.network,'eth');
  await api('/portfolio/wallet',{family:'evm',address:''});
  assert.equal((await api('/portfolio')).totalUsd,200);
  await assert.rejects(api('/portfolio/wallet',{family:'evm',address:wallet}),{status:400});
  await assert.rejects(api('/portfolio/wallet',{family:'foo',address:''}),{status:400});
});
test('observed portfolio values isolate device and source and skip incomplete reads',async t=>{
  let now=1800000000000,usd=100;
  const api=make(t,{now:()=>now,price:async()=>({usd})});
  await api('/portfolio/manual',{asset:sol,quantity:2});
  await api('/portfolio');
  usd=110;
  assert.deepEqual((await api('/portfolio')).history.map(x=>x.usd),[220]);
  now+=900000;
  usd=115;
  assert.deepEqual((await api('/portfolio')).history.map(x=>x.usd),[220,230]);
  now+=900000;
  usd=null;
  assert.equal((await api('/portfolio')).history.length,2);
  assert.equal((await api('/portfolio',undefined,{wallet})).history.length,0);
  assert.equal((await api('/portfolio',undefined,{device:'b'})).history.length,0);
});
test('backtest aligns UTC day buckets, drops incomplete series, and reports coverage',async t=>{
  const day=86400000,now=21000*day+1;
  const api=make(t,{now:()=>now,cg:async(path)=>{
    if(!path.includes('market_chart'))throw Error('fallback');
    const prices=Array.from({length:path.includes('solana')?8:6},(_,i)=>[now-(8-i)*day,100+i]);
    return {prices};
  }});
  await api('/portfolio/manual',{asset:sol,quantity:3});
  await api('/portfolio/manual',{asset:{...sol,id:'other'},quantity:1});
  const r=await api('/portfolio/history',undefined,{q:{days:'7'}});
  assert.equal(r.covered,1);
  assert.equal(r.total,2);
  assert.equal(r.coveragePct,75);
  assert.equal(r.values.length,8);
  assert.equal(r.values[0].usd,300);
  assert.equal(r.values.at(-1).usd,321);
  await assert.rejects(api('/portfolio/history',undefined,{q:{days:366}}),{status:400});
});
