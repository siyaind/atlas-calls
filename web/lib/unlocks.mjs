// An issuer's maximum is an upper bound, never a prediction of circulating supply.
const hour=3600000
const strkUrl='https://docs.starknet.io/learn/protocol/strk'
const zkUrl='https://docs.zknation.io/zk-token/zk-token'
const pythUrl='https://docs.pyth.network/pyth-token/pyth-distribution'
const governance='https://raw.githubusercontent.com/pyth-network/governance/main/'
const pythConfig='6RYqefZNXXATuXrgXfSxi9rDj9JS1bi5CQkRwyyQ72Bd'
const pythProgram='pytS9TjG1qyAZypk7n8rw8gfW9sUaqqYyMhJQ4E7JCQ'
function requireData(ok){if(!ok)throw Error('Unlock source unavailable or changed')}
function series(first,last,day,meta){
 const rows=[]
 for(let n=first;n<=last;n++){
  const at=Date.UTC(Math.floor(n/12),n%12,day)
  rows.push({...meta,at,precision:day===1?'month':'day',type:'scheduled',amountType:'maximum'})
 }
 return rows
}

// Fail closed on a modified allocation, cadence or end date until it is reviewed.
export function starknet(text){
 requireData(/Investors and Early Contributors/i.test(text)&&
  /Up to 1\.27% \(127 million tokens\) [^.]*unlocked on the 15th of each month, starting April 15, 2025, and going through March 15, 2027/i.test(text))
 return series(2025*12+3,2027*12+2,15,{
  symbol:'STRK',coinId:'starknet',amount:127000000,source:'Starknet',url:strkUrl,
  detail:'Investors and early contributors · monthly maximum · time unspecified'
 })
}
export function zkNation(text){
 requireData(text.includes('Supply Cap of 21,000,000,000')&&
  /Investor and team tokens [^\n]*After June 2025, a maximum of 0\.8% token supply will unlock monthly until June 2028\./i.test(text))
 return series(2025*12+6,2028*12+5,1,{
  symbol:'ZK',coinId:'zksync',amount:21000000000*8/1000,source:'ZK Nation',url:zkUrl,
  detail:'Investors and team · monthly maximum · day unspecified'
 })
}

// The on-chain vesting anchor predates launch. Use the issuer's four 365-day
// periods, not an extrapolation of calendar anniversaries from the launch day.
export function pyth(account,supply,utils){
 requireData(account?.owner===pythProgram&&account.executable===false&&account.data?.[1]==='base64')
 const b=Buffer.from(account.data[0],'base64')
 requireData(b.length===10240&&b.subarray(0,8).toString('hex')==='95089ccaa0fcb0d9'&&b[8]===255&&
  b.subarray(41,73).toString('hex')==='f5edec8471c75624ebc4079a634326d96a689e6157d79abe8f5a6f94472853bc'&&
  b[114]===0&&b[179]===1)
 const start=Number(b.readBigInt64LE(180))*1000
 requireData(start===1684591200000&&
  /periodicVestingAfterListing:\s*\{\s*initialBalance: PythBalance.fromString\(['"]8,500,000,000['"]\).toBN\(\),\s*periodDuration: ONE_YEAR,\s*numPeriods: new BN\(4\)/.test(supply)&&
  /ONE_YEAR = new BN\(3600 \* 24 \* 365\)/.test(utils))
 return [1,2,3,4].map(n=>({
  at:start+n*365*24*hour,symbol:'PYTH',coinId:'pyth-network',amount:8500000000/4,
  source:'Pyth Network',url:pythUrl,type:'scheduled',precision:'time',amountType:'scheduled',
  detail:'Global vesting schedule · tranche '+n+' of 4 · actual distributions may differ'
 }))
}

export function unlockRows(rows,now){
 return rows.flatMap(r=>{
  const date=r?.upcomingEvent?.unlockDate
  if(typeof date!=='string'||!/^\d{4}-\d{2}-\d{2}(?:$|T.*(?:Z|[+-]\d{2}:\d{2})$)/.test(date))return []
  const at=Date.parse(date),symbol=r.tokenSymbol?.trim?.()
  const raw=r.upcomingEvent?.cliffUnlocks?.totalCliffAmount
  const amount=['string','number'].includes(typeof raw)?Number(raw):NaN
  if(!(at>now&&symbol&&Number.isFinite(amount)&&amount>0))return []
  return [{at,symbol,amount,source:'Tokenomist',url:'https://tokenomist.ai/',type:'cliff',
   precision:date.length===10?'day':'time',amountType:'scheduled',detail:'Upcoming cliff unlock'}]
 }).sort((a,b)=>a.at-b.at)
}

export function createUnlockFeed({fetchImpl=fetch,now=Date.now}={}){
 const cache=new Map(),pending=new Map()
 async function read(url,options={}){
  const response=await fetchImpl(url,{...options,redirect:'error',signal:AbortSignal.timeout(5000)})
  requireData(response.ok)
  return response
 }
 const text=async url=>(await read(url)).text()
 const issuers={
  STRK:async()=>starknet(await text(strkUrl+'.md')),
  ZK:async()=>zkNation(await text(zkUrl+'.md')),
  PYTH:async()=>{
   const [rpc,supply,utils]=await Promise.all([
    read('https://api.mainnet-beta.solana.com',{method:'POST',headers:{'content-type':'application/json'},
     body:JSON.stringify({id:1,jsonrpc:'2.0',method:'getAccountInfo',params:[pythConfig,{encoding:'base64',commitment:'finalized'}]})}).then(r=>r.json()),
    text(governance+'frontend/pages/api/v1/cmc/supply.ts'),text(governance+'staking/app/api_utils.ts')
   ])
   return pyth(rpc.result?.value,supply,utils)
  }
 }
 async function cached(name,load){
  const prior=cache.get(name)
  if(prior?.until>now())return prior
  if(pending.has(name))return pending.get(name)
  const job=(async()=>{
   let item
   try{
    const rows=await load()
    item={rows,checkedAt:now(),until:now()+hour,stale:false}
   }catch{
    const usable=prior?.rows&&now()-prior.checkedAt<24*hour
    item={rows:usable?prior.rows:null,checkedAt:usable?prior.checkedAt:null,
     until:Math.min(now()+60000,usable?prior.checkedAt+24*hour:Infinity),stale:true}
   }
   cache.set(name,item)
   return item
  })().finally(()=>pending.delete(name))
  pending.set(name,job)
  return job
 }
 function pack(items,source,note){
  const ready=items.filter(i=>i.rows)
  const events=ready.flatMap(i=>i.rows.filter(e=>e.at>now())
   .map(e=>({...e,checkedAt:i.checkedAt,stale:i.stale}))).sort((a,b)=>a.at-b.at)
  return {enabled:ready.length>0,events,source,note,stale:ready.some(i=>i.stale),
   partial:source!=='Tokenomist'||items.length!==ready.length||ready.some(i=>i.stale),
   checkedAt:ready.length?Math.min(...ready.map(i=>i.checkedAt)):null}
 }
 return async function feed(key){
  let paid
  if(key){
   paid=await cached('Tokenomist',async()=>{
    const r=await read('https://api.tokenomist.ai/v5/unlock/events/upcoming',{headers:{'x-api-key':key}})
    const raw=await r.json()
    requireData(raw.status&&Array.isArray(raw.data))
    const rows=unlockRows(raw.data,now())
    requireData(!raw.data.length||rows.length)
    return rows
   })
   if(paid.rows&&!paid.stale)return pack([paid],'Tokenomist','Upcoming cliff unlocks only')
  }
  const entries=Object.entries(issuers)
  const items=await Promise.all(entries.map(([name,load])=>cached(name,load)))
  const unavailable=entries.filter((_,i)=>!items[i].rows).map(([name])=>name)
  if(unavailable.length===entries.length&&paid?.rows)return pack([paid],'Tokenomist','Cached cliff unlocks · refresh unavailable')
  return pack(items,'Issuer schedules',[
   key?'Tokenomist unavailable':null,'Selected issuer schedules only · amounts may be maximums',
   unavailable.length?'Unavailable · '+unavailable.join(', '):null
  ].filter(Boolean).join(' · '))
 }
}
const feed=createUnlockFeed()
export function upcomingUnlocks(){return feed(process.env.TOKENOMIST_API_KEY)}
