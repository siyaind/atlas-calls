import {test} from 'node:test'
import assert from 'node:assert/strict'
import {createUnlockFeed,pyth,unlockRows,starknet,zkNation} from './unlocks.mjs'

const day=86400000,now=Date.UTC(2026,11,15)
const strk='Investors and Early Contributors. Up to 1.27% (127 million tokens) will be unlocked on the 15th of each month, starting April 15, 2025, and going through March 15, 2027'
const zk='Supply Cap of 21,000,000,000. Investor and team tokens follow this rule. After June 2025, a maximum of 0.8% token supply will unlock monthly until June 2028.'
test('issuer limits keep the advertised calendar precision and expire',()=>{
 const s=starknet(strk)
 assert.equal(s.length,24)
 assert.equal(s.at(-1).at,Date.UTC(2027,2,15))
 assert.equal(s[0].amountType,'maximum')
 const z=zkNation(zk)
 assert.equal(z.length,36)
 assert.equal(z[0].precision,'month')
 assert.equal(z.at(-1).amount,168000000)
 assert.throws(()=>zkNation(zk.replace('0.8%','0.6%')))
 assert.throws(()=>starknet(strk.replace('15th','16th')))
})
test('PYTH verifies owner, discriminator, mint, vesting clock and issuer terms',()=>{
 const b=Buffer.alloc(10240)
 b.write('95089ccaa0fcb0d9',0,'hex')
 b[8]=255
 b.write('f5edec8471c75624ebc4079a634326d96a689e6157d79abe8f5a6f94472853bc',41,'hex')
 b[179]=1
 b.writeBigInt64LE(1684591200n,180)
 const account=()=>({owner:'pytS9TjG1qyAZypk7n8rw8gfW9sUaqqYyMhJQ4E7JCQ',executable:false,data:[b.toString('base64'),'base64']})
 const supply="periodicVestingAfterListing: { initialBalance: PythBalance.fromString('8,500,000,000').toBN(), periodDuration: ONE_YEAR, numPeriods: new BN(4)"
 const utils='ONE_YEAR = new BN(3600 * 24 * 365)'
 const row=pyth(account(),supply,utils).at(-1)
 assert.equal(row.at,Date.UTC(2027,4,19,14))
 assert.equal(row.amount,2125000000)
 assert.throws(()=>pyth({...account(),owner:'wrong'},supply,utils))
 assert.throws(()=>pyth(account(),supply,''))
 for(const pos of [0,41,114,179,180]){
  b[pos]^=1
  assert.throws(()=>pyth(account(),supply,utils))
  b[pos]^=1
 }
})
test('Tokenomist is preferred and rejects invalid sizes, malformed events and past dates',async()=>{
 const row={tokenSymbol:'TEST',upcomingEvent:{unlockDate:'2027-01-15',cliffUnlocks:{totalCliffAmount:100}}}
 const feed=createUnlockFeed({now:()=>now,fetchImpl:async(url,opts)=>{
  assert.match(url,/^https:\/\/api\.tokenomist\.ai\//)
  assert.equal(opts.headers['x-api-key'],'fixture')
  return Response.json({status:true,data:[row]})
 }})
 assert.equal((await feed('fixture')).events[0].type,'cliff')
 assert.deepEqual(unlockRows([row],Date.UTC(2027,0,15)),[])
 for(const bad of [true,-1,0,'Infinity',null]){
  row.upcomingEvent.cliffUnlocks.totalCliffAmount=bad
  assert.deepEqual(unlockRows([row,null],now),[])
 }
})
test('issuer fallback never forwards paid credentials and bounds stale rows on failure',async()=>{
 let clock=now,requests=0
 const feed=createUnlockFeed({now:()=>clock,fetchImpl:async(url,opts)=>{
  if(!url.includes('tokenomist'))assert.equal(opts.headers?.['x-api-key'],undefined)
  if(url.includes('starknet')&&clock===now){requests++;return new Response(strk)}
  throw Error('offline')
 }})
 const [data]=await Promise.all([feed('fixture'),feed('fixture')])
 assert.equal(requests,1)
 assert.equal(data.partial,true)
 assert.equal(data.stale,false)
 assert.equal(data.events.length,3)
 assert(data.events.every(e=>e.at>clock))
 clock+=day/2
 assert.equal((await feed()).events[0].stale,true)
 clock+=day/2
 assert.equal((await feed()).enabled,false)
})
