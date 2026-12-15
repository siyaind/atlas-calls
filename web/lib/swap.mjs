import {planFor,claim,complete} from './swap-plans.mjs'
import {learn} from './route-model.mjs'
import {orcaQuote,orcaInstructions,orcaProgram} from './orca.mjs'
import {imageOf} from './images.mjs'
export {init} from './route-model.mjs'
// Only the backend calls the public routers. A user's signature is always required.
import { createRequire } from 'node:module'
import { createHash, createPublicKey, randomUUID, verify } from 'node:crypto'
const require = createRequire(new URL('../package.json', import.meta.url))
const { PublicKey, ComputeBudgetProgram, SystemProgram, VersionedTransaction, TransactionMessage,
  TransactionInstruction, AddressLookupTableAccount, Connection } = require('@solana/web3.js')
const { TOKEN_PROGRAM_ID, TOKEN_2022_PROGRAM_ID, ASSOCIATED_TOKEN_PROGRAM_ID, unpackMint,
  getAssociatedTokenAddressSync, createTransferCheckedInstruction, unpackAccount } = require('@solana/spl-token')

export const SOL = 'So11111111111111111111111111111111111111112'
export const USDC = 'EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v'
const JUP = 'https://api.jup.ag/swap/v2/build'
const RAY = 'https://transaction-v1.raydium.io'
const atlasBps = 10
const ttl = 35_000
const pending = new Map()
const quotePayer = 'Vote111111111111111111111111111111111111111'
const mainnetGenesis = '5eykt4UsFv8P8NJdTREpY1vzqKqZKvdpKuc147dw2N9d'
const jupiterProgram = 'JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4'
const raydiumPrograms = new Set([
  '675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8',
  'CPMMoo8L3F4NbTegBCKVNunggL7H1ZpdTHKxQB5qKP1C',
  'CAMMCzo5YL8w4VFF8KVHrK22GGUsp5VTaW7grrKgrWqK',
  '5quBtoiQqxF9Jv6KYKctB59NT3gtJD2Y65kdnB1Uev3h',
  'routeUGWgWzqBWFcrCfv8tritsqukccJPu3q5GPP3xS'
])
const key = s => new PublicKey(s)
const b64 = s => Buffer.from(s, 'base64')
const assert = (condition, message = 'Unverified route') => {
  if (!condition) throw new Error(message)
}
export function validAddress(s) {
  try { return typeof s === 'string' && s.length <= 44 && key(s).toBase58() === s }
  catch { return false }
}
export function format(n, decimals) {
  const s = String(n).padStart(decimals + 1, '0')
  return decimals ? (s.slice(0,-decimals) + '.' + s.slice(-decimals)).replace(/0+$/, '').replace(/\.$/, '') : s
}
export function size(amount, decimals) {
  assert(typeof amount === 'string' && /^\d{1,20}(\.\d{1,18})?$/.test(amount), 'Invalid amount')
  const [a, b = ''] = amount.split('.')
  assert(b.length <= decimals, 'Too many decimals for this token')
  const input = BigInt(a + b.padEnd(decimals,'0'))
  // Integer floor. Reject amounts too small to collect even one atomic unit.
  const fee = input * BigInt(atlasBps) / 10000n
  assert(input <= 18446744073709551615n && fee > 0n, 'Amount outside supported range')
  return { input, fee, routed: input - fee }
}

async function fetchJson(url, options = {}) {
  const response = await fetch(url, { ...options, redirect: 'error', signal: AbortSignal.timeout(7000) })
  assert(response.ok)
  return response.json()
}
export function rpc() {
  return new Connection(process.env.SOLANA_RPC_URL || 'https://api.mainnet-beta.solana.com', {
    commitment:'confirmed', disableRetryOnRateLimit:true,
    fetch: (url, opts) => fetch(url, {...opts, signal: AbortSignal.timeout(7500)})
  })
}
async function mintInfo(connection, mint) {
  if (mint === SOL || mint === USDC) return {mint, decimals:mint === SOL ? 9 : 6, program:TOKEN_PROGRAM_ID}
  const info = await connection.getAccountInfo(key(mint))
  assert(info && (info.owner.equals(TOKEN_PROGRAM_ID) || info.owner.equals(TOKEN_2022_PROGRAM_ID)))
  const details = unpackMint(key(mint), info, info.owner)
  assert(details.isInitialized && details.decimals <= 18)
  return {mint, decimals:details.decimals, program:info.owner}
}
function ata(a, owner) {
  return getAssociatedTokenAddressSync(key(a.mint), owner, true, a.program)
}
export function normalize(provider, raw, params) {
  const jup = provider === 'Jupiter'
  const q = jup ? raw : raw?.data
  assert(jup ? q.swapMode === 'ExactIn' : raw.success && q.swapType === 'BaseIn')
  assert(q.inputMint === params.inputMint && q.outputMint === params.outputMint)
  assert((jup ? q.inAmount : q.inputAmount) === params.amount && q.slippageBps === params.slippageBps)
  const output = BigInt(jup ? q.outAmount : q.outputAmount)
  const floor = BigInt(q.otherAmountThreshold)
  assert(output >= floor && floor > 0n &&
    floor >= output * (10000n - BigInt(params.slippageBps)) / 10000n)
  const hops = q.routePlan.length
  assert(hops > 0)
  const impact = q.priceImpactPct == null ? null : Math.abs(Number(q.priceImpactPct)) * (jup ? 100 : 1)
  assert(impact === null || Number.isFinite(impact))
  return { provider, output, floor, hops, impact, raw }
}
async function quotes(params, wallet, directConnection) {
  // /order has a 50 bps referral minimum. /build allows a single custom 10 bps
  // transfer alongside the swap. Raydium can share some of the same liquidity.
  const headers = process.env.JUPITER_API_KEY ? {'x-api-key':process.env.JUPITER_API_KEY} : {}
  const providers=[
    fetchJson(JUP+'?'+new URLSearchParams({...params, taker:wallet || quotePayer, maxAccounts:48}), {headers})
      .then(q=>normalize('Jupiter', q, params)),
    fetchJson(RAY+'/compute/swap-base-in?'+new URLSearchParams({...params, txVersion:'V0'}))
      .then(q=>normalize('Raydium', q, params))
  ]
  if(directConnection)providers.push(boundedOrca(directConnection,params))
  const results=await Promise.allSettled(providers)
  return results.filter(r=>r.status === 'fulfilled'&&r.value).map(r=>r.value)
}
async function boundedOrca(connection,params){
  let timer
  try{
    return await Promise.race([orcaQuote(connection,params),
      new Promise(resolve=>{timer=setTimeout(()=>resolve(null),3500)})])
  }finally{clearTimeout(timer)}
}
export const pair=(a,b)=>{const c=rpc();return Promise.all([mintInfo(c,a),mintInfo(c,b)])}
function outputFee(a,b){return ![SOL,USDC].includes(a)&&[SOL,USDC].includes(b)}
export function net(route,feeOnOutput,fee){
 const charge=feeOnOutput?route.output/1000n:fee
 if(!charge||feeOnOutput&&charge>=route.floor)return null
 const adjustment=feeOnOutput?charge:0n
 return {...route,fee:charge,output:route.output-adjustment,floor:route.floor-adjustment}
}
export function units(value,decimals){
 const [a,b='']=value.split('.')
 return BigInt(a+b.padEnd(decimals,'0'))
}
export async function marketFloor(plan){
 const {inputMint,outputMint,slippageBps,amount,target}=plan
 const [a,b]=await pair(inputMint,outputMint)
 const output=outputFee(inputMint,outputMint)
 const s=size(amount,a.decimals)
 const routes=await quotes({inputMint,outputMint,slippageBps,amount:String(output?s.input:s.routed)})
 if(!routes.length)throw new Error('No fresh quotes')
 return routes.some(r=>net(r,output,s.fee)?.floor>=units(target,b.decimals))
}

export function combine(left,right,total,slippage){
 const a=left?.find(x=>x.provider==='Jupiter'),b=right?.find(x=>x.provider==='Raydium')
 if(!a||!b)return
 const pools=a.raw.routePlan.map(x=>x.swapInfo?.ammKey)
 const others=b.raw.data.routePlan.map(x=>x.poolId)
 if(pools.some(x=>!x)||others.some(x=>!x||pools.includes(x)))return
 const output=a.output+b.output,floor=a.floor+b.floor
 if(floor<output*(10000n-BigInt(slippage))/10000n)return
 const leftIn=BigInt(a.raw.inAmount),rightIn=BigInt(b.raw.data.inputAmount)
 if(leftIn+rightIn!==total||leftIn!==total/2n)return
 return {provider:'Jupiter + Raydium',output,floor,hops:a.hops+b.hops,
   impact:a.impact===null||b.impact===null?null:Math.max(a.impact,b.impact),
   legs:[{route:a,routed:leftIn},{route:b,routed:rightIn}]}
}
async function splitQuote(params,wallet){
 const total=BigInt(params.amount)
 const left=total/2n
 const a=await quotes({...params,amount:String(left)},wallet)
 const b=total===2n*left?a:await quotes({...params,amount:String(total-left)},wallet)
 return combine(a,b,total,params.slippageBps)
}

function ix(o) {
  return new TransactionInstruction({programId:key(o.programId), data:b64(o.data),
    keys:o.accounts.map(a=>({...a, pubkey:key(a.pubkey)}))})
}
async function routeInstructions(route, c) {
  if(route.provider==='Orca')return orcaInstructions(route,c)
  const {wallet, connection, from, to} = c
  let instructions, lookupKeys
  if (route.provider === 'Jupiter') {
    const r = route.raw
    assert(!r.tipInstruction && !r.otherInstructions?.length)
    instructions = [...(r.setupInstructions||[]), r.swapInstruction, r.cleanupInstruction].filter(Boolean).map(ix)
    lookupKeys = Object.keys(r.addressesByLookupTableAddress || {}).map(key)
  } else {
    const r = await fetchJson(RAY+'/transaction/swap-base-in', {
      method:'POST', headers:{'content-type':'application/json'},
      body:JSON.stringify({swapResponse:route.raw, txVersion:'V0', wallet:String(wallet),
        computeUnitPriceMicroLamports:'5000', wrapSol:from.mint===SOL, unwrapSol:to.mint===SOL,
        inputAccount:from.mint===SOL ? undefined : String(ata(from,wallet))})
    })
    assert(r.success && r.data.length === 1)
    const tx = VersionedTransaction.deserialize(b64(r.data[0].transaction))
    assert(tx.message.staticAccountKeys[0].equals(wallet) && tx.signatures.length === 1)
    lookupKeys = tx.message.addressTableLookups.map(l=>l.accountKey)
    instructions = tx.message
  }
  // Resolve tables from RPC, never trust the remote builder's copy.
  const infos = lookupKeys.length ? await connection.getMultipleAccountsInfo(lookupKeys) : []
  const tables = infos.map((v,i) => new AddressLookupTableAccount({
    key:lookupKeys[i], state:AddressLookupTableAccount.deserialize(v.data)
  }))
  if (!Array.isArray(instructions)) {
    instructions = TransactionMessage.decompile(instructions, {addressLookupTableAccounts:tables}).instructions
  }
  return { instructions:instructions.filter(i=>!i.programId.equals(ComputeBudgetProgram.programId)), tables }
}

function validateInstructions(route, c, instructions) {
  const wsol = ata({mint:SOL,program:TOKEN_PROGRAM_ID},c.wallet)
  const destination = ata(c.to,c.wallet)
  let swaps = 0
  for (const i of instructions) {
    const id = String(i.programId), keys = i.keys.map(k=>k.pubkey)
    assert(i.keys.every(k=>!k.isSigner || k.pubkey.equals(c.wallet)))
    if (route.provider === 'Jupiter' ? id === jupiterProgram :
        route.provider === 'Orca' ? id===orcaProgram() :
        route.provider === 'Raydium' && raydiumPrograms.has(id)) {
      swaps++
    } else if (i.programId.equals(ASSOCIATED_TOKEN_PROGRAM_ID)) {
      assert(keys[0].equals(c.wallet) && keys[2].equals(c.wallet) &&
        (keys[1].equals(wsol) || keys[1].equals(destination)) &&
        (i.data.length === 0 || i.data[0] === 1))
    } else if (i.programId.equals(SystemProgram.programId)) {
      assert(c.from.mint === SOL && i.data.readUInt32LE(0)===2 && i.data.readBigUInt64LE(4)===c.routed &&
        keys[0].equals(c.wallet) && keys[1].equals(wsol))
    } else if (i.programId.equals(TOKEN_PROGRAM_ID)) {
      assert(keys[0].equals(wsol) && (i.data[0]===17 ||
        (i.data[0]===9 && keys[1].equals(c.wallet) && keys[2].equals(c.wallet))))
    } else throw new Error('Unexpected program')
  }
  assert(swaps > 0)
}

// A route may write pool accounts, but it must not have write access to additional
// token accounts belonging to this wallet or use its mint or freeze authority.
export async function guardWritable(connection,instructions,addresses){
  const allowed=new Set(addresses.map(String))
  const extras=[...new Map(instructions.flatMap(i=>i.keys)
    .filter(k=>k.isWritable&&!allowed.has(String(k.pubkey))).map(k=>[String(k.pubkey),k.pubkey])).values()]
  assert(extras.length<=80)
  if(!extras.length)return
  const infos=await connection.getMultipleAccountsInfo(extras)
  assert(infos.length===extras.length)
  const owner=addresses[0].toBuffer()
  for(const a of infos){
    if(!a||(!a.owner.equals(TOKEN_PROGRAM_ID)&&!a.owner.equals(TOKEN_2022_PROGRAM_ID)))continue
    assert(!a.data.includes(owner),'Unrelated wallet authority')
  }
}

// A constant budget keeps network charges identical across candidates.
async function build(route, c) {
  const {wallet, from, to, recipient, connection, fee} = c
  const pieces=await Promise.all((route.legs||[{route,routed:c.routed}]).map(async leg=>{
    const piece=await routeInstructions(leg.route,c)
    validateInstructions(leg.route,{...c,routed:leg.routed},piece.instructions)
    return piece
  }))
  const instructions=pieces.flatMap(p=>p.instructions)
  const tables=[...new Map(pieces.flatMap(p=>p.tables).map(t=>[String(t.key),t])).values()]
  const currency=c.feeOnOutput?to:from
  const charge = currency.mint === SOL
    ? SystemProgram.transfer({fromPubkey:wallet,toPubkey:recipient,lamports:fee})
    : createTransferCheckedInstruction(ata(currency,wallet), key(currency.mint), ata(currency,recipient), wallet,
        fee, currency.decimals)
  const message = new TransactionMessage({payerKey:wallet,recentBlockhash:c.blockhash,instructions:[
    ComputeBudgetProgram.setComputeUnitLimit({units:1_400_000}),
    ComputeBudgetProgram.setComputeUnitPrice({microLamports:5_000}),
    ...(c.feeOnOutput?[...instructions,charge]:[charge,...instructions])
  ]}).compileToV0Message(tables)
  const tx = new VersionedTransaction(message)
  assert(tx.signatures.length===1 && tx.serialize().length<=1232)
  const addresses = [wallet, ata(from,wallet), ata(to,wallet), currency.mint===SOL?recipient:ata(currency,recipient)]
  const [pre, gas] = await Promise.all([
    connection.getMultipleAccountsInfo(addresses), connection.getFeeForMessage(message),
    guardWritable(connection,instructions,addresses)
  ])
  assert(gas.value===12000 && pre[0]?.owner.equals(SystemProgram.programId))
  // Do not allow a route to close an existing wrapped-SOL token account.
  if (from.mint===SOL) assert(!pre[1])
  if (to.mint===SOL) assert(!pre[2])
  const result = await connection.simulateTransaction(tx,{sigVerify:false,commitment:'confirmed',
    accounts:{encoding:'base64',addresses:addresses.map(String)}})
  assert(!result.value.err && result.value.accounts?.length === 4)
  const post = result.value.accounts.map(a=>a ? {...a, owner:key(a.owner), data:b64(a.data[0])} : null)
  assert(post[0]?.owner.equals(SystemProgram.programId) && !post[0].executable && post[0].data.length===0)
  const units = (a,i,m,owner) => {
    if (!a) return 0n
    const t = unpackAccount(addresses[i],a,m.program)
    assert(t.owner.equals(owner) && t.mint.equals(key(m.mint)) && !t.isFrozen)
    if(a===post[i]){
      const prior=pre[i]?unpackAccount(addresses[i],pre[i],m.program):null
      assert(String(t.delegate||"")===String(prior?.delegate||"") &&
        String(t.closeAuthority||"")===String(prior?.closeAuthority||"") &&
        t.delegatedAmount===(prior?.delegatedAmount??0n))
    }
    return t.amount
  }
  const sol = a=>BigInt(a?.lamports||0)
  const rent = to.mint!==SOL && !pre[2] ? sol(post[2]) : 0n
  assert(rent<=3_000_000n)
  const solDelta = sol(post[0])-sol(pre[0])+BigInt(gas.value)+rent
  if (from.mint===SOL) {
    assert(solDelta === -c.input)
  } else {
    assert(post[1] && units(pre[1],1,from,wallet)-units(post[1],1,from,wallet)===c.input)
  }
  if(currency.mint===SOL)assert(sol(post[3])-sol(pre[3])===fee)
  else assert(units(post[3],3,currency,recipient)-units(pre[3],3,currency,recipient)===fee)
  const received=to.mint===SOL?solDelta:units(post[2],2,to,wallet)-units(pre[2],2,to,wallet)
  if (to.mint===SOL) assert(solDelta>=route.floor)
  else {
    assert(units(post[2],2,to,wallet)-units(pre[2],2,to,wallet)>=route.floor)
    if (from.mint!==SOL) assert(solDelta===0n)
  }
  return {tx,received,rent:format(rent,9),gas:format(gas.value,9)}
}

// A preview can compare prices without a wallet. Execution ranks only routes
// that passed simulation for this wallet and exact input. Network fees are
// identical for all signable routes. Deposits for new accounts are separate.
export function rank(routes) {
  return [...routes].sort((a,b) => {
    if (!!a.ready !== !!b.ready) return a.ready ? -1 : 1
    for (const field of ['forecast','output','floor']) {
      if (a[field] !== b[field]) return a[field] > b[field] ? -1 : 1
    }
    return a.hops-b.hops
  })
}
function enabled() {
  return process.env.ATLAS_ENABLE_SWAPS === 'true' &&
    validAddress(process.env.ATLAS_FEE_WALLET) && !!process.env.SOLANA_RPC_URL
}

// Only public transaction IDs are needed to reconcile local receipts. Unknown
// signatures are never treated as failed transactions or sent again.
function validSignature(id) {
  if (typeof id!=='string' || !/^[1-9A-HJ-NP-Za-km-z]{64,88}$/.test(id)) return false
  const alphabet='123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'
  let n=0n
  for(const c of id)n=58n*n+BigInt(alphabet.indexOf(c))
  return n>0n && id.match(/^1*/)[0].length+Math.ceil(n.toString(16).length/2)===64
}

export function receiptAmounts(tx,signature,outputMint) {
  const meta=tx?.meta, transaction=tx?.transaction
  if(!meta||transaction?.signatures?.[0]!==signature||!Number.isSafeInteger(meta.fee))return {}
  const fees={networkSOL:format(meta.fee,9)}
  if(meta.err!==null)return fees
  if(outputMint===SOL){
    const before=meta.preBalances?.[0],after=meta.postBalances?.[0]
    if(!Number.isSafeInteger(before)||!Number.isSafeInteger(after))return fees
    const received=BigInt(after)-BigInt(before)+BigInt(meta.fee)
    return received>0n?{...fees,received:format(received,9),depositSOL:'0'}:fees
  }
  const message=transaction.message
  const payer=String((message?.staticAccountKeys??message?.accountKeys)?.[0]??'')
  if(!validAddress(payer)||!Array.isArray(meta.preTokenBalances)||!Array.isArray(meta.postTokenBalances))return fees
  const owned=x=>x.owner===payer&&x.mint===outputMint
  const matching=meta.postTokenBalances.filter(owned)
  if(!matching.length)return fees
  const decimals=matching[0].uiTokenAmount.decimals
  const sum=rows=>rows.filter(owned).reduce((total,x)=>total+BigInt(x.uiTokenAmount.amount),0n)
  const received=sum(meta.postTokenBalances)-sum(meta.preTokenBalances)
  if(received<=0n||!Number.isInteger(decimals)||decimals>18||decimals<0)return fees
  const details={...fees,received:format(received,decimals)}
  let deposit=0n
  for(const {accountIndex:i} of matching){
    if(meta.preBalances?.[i]!==0)continue
    if(!Number.isSafeInteger(meta.postBalances?.[i]))return details
    deposit+=BigInt(meta.postBalances[i])
  }
  return {...details,depositSOL:format(deposit,9)}
}

export async function receiptStatus({body,fail},connection=rpc()) {
  const {signatures,outputMints}=body
  if(!Array.isArray(signatures)||!signatures.length||signatures.length>20||
    !signatures.every(validSignature)||new Set(signatures).size!==signatures.length)fail(400,'Invalid transaction IDs')
  if(outputMints!==undefined&&(!Array.isArray(outputMints)||outputMints.length!==signatures.length||
    signatures.length>5||!outputMints.every(validAddress)))fail(400,'Invalid transaction mints')
  const result=await connection.getSignatureStatuses(signatures,{searchTransactionHistory:true}).catch(()=>null)
  if(result?.value?.length!==signatures.length)fail(503,'Transaction status unavailable')
  return {receipts:await Promise.all(signatures.map(async(signature,i)=>{
    const row=result.value[i]
    const final=['confirmed','finalized'].includes(row?.confirmationStatus)
    const receipt={signature,status:final?(row.err?'Failed':'Confirmed'):row?'Submitted':'Unknown'}
    if(final&&outputMints)try{
      const tx=await connection.getTransaction(signature,{commitment:'confirmed',maxSupportedTransactionVersion:0})
      Object.assign(receipt,receiptAmounts(tx,signature,outputMints[i]))
    }catch{/* A lagging metadata index cannot revoke the observed chain status. */}
    return receipt
  }))}
}

// Read-only recovery for MWA signAndSendTransactions. The wallet may have
// published a transaction before the Android activity received its response.
// Even a returned signature must match the exact reviewed message and payer.
export async function reconcileWalletSwap({body,fail},connection=rpc()) {
  const {wallet,digest,signature='',outputMint}=body
  if(!validAddress(wallet)||!validAddress(outputMint)||
      typeof digest!=='string'||!/^[0-9a-f]{64}$/.test(digest)||
      (signature!==''&&!validSignature(signature)))fail(400,'Invalid wallet receipt')
  const options={commitment:'confirmed',maxSupportedTransactionVersion:0}
  const read=async id=>{
    const tx=await connection.getTransaction(id,options)
    const msg=tx?.transaction?.message
    if(!tx?.meta||tx.transaction.signatures.length!==1||tx.transaction.signatures[0]!==id||
        msg?.staticAccountKeys?.[0]?.toBase58()!==wallet||
        createHash('sha256').update(msg.serialize()).digest('hex')!==digest)return null
    return {digest,signature:id,status:tx.meta.err===null?'Confirmed':'Failed',...receiptAmounts(tx,id,outputMint)}
  }
  try {
    if(signature)return await read(signature)??{status:'Unknown'}
    // Bounded search only when no ID made it back to the app.
    const recent=await connection.getSignaturesForAddress(key(wallet),{limit:5},'confirmed')
    const results=await Promise.allSettled(recent.map(r=>read(r.signature)))
    const match=results.find(r=>r.status==='fulfilled'&&r.value)
    if(match)return match.value
    if(results.some(r=>r.status==='rejected'))throw Error('Metadata unavailable')
    return {status:'Unknown'}
  }catch{fail(503,'Wallet receipt temporarily unavailable')}
}

async function readiness({q,wallet,db,fail}) {
  const {inputMint,outputMint}=q
  if(!validAddress(inputMint)||!validAddress(outputMint)||inputMint===outputMint)fail(400,'Invalid Solana pair')
  const feeOnOutput=outputFee(inputMint,outputMint)
  const preview=reason=>({feeOnOutput,feeBps:atlasBps,adaptive:false,reason})
  if(!enabled())return preview('Preview only · Execution disabled')
  if(!wallet)return preview('Preview only · Wallet required for simulation')
  if(wallet===process.env.ATLAS_FEE_WALLET)return preview('Preview only · Fee recipient cannot trade')
  const connection=rpc()
  try {
    const [from,to]=await Promise.all([inputMint,outputMint].map(m=>mintInfo(connection,m)))
    if(!from.program.equals(TOKEN_PROGRAM_ID)||!to.program.equals(TOKEN_PROGRAM_ID))return preview('Token-2022 · Preview only')
    const issue=await feeAvailability(connection,feeOnOutput?to:from,key(process.env.ATLAS_FEE_WALLET),0n)
    if(issue)return preview(issue.includes('inactive')?'SOL fee account inactive · Amount check required':issue)
  }catch{return preview('Execution checks unavailable')}
  const bucket=Math.floor(Date.now()/60000)
  const trained=db.prepare('SELECT venue FROM route_samples WHERE pair=? AND at>=? AND at<? GROUP BY venue HAVING COUNT(*)>=5')
    .all(inputMint+'/'+outputMint,bucket-7*1440,bucket)
  // This is an eligibility hint. Exact-size neighbours and simulations must
  // still qualify at quote time before any adaptive forecast can be used.
  return {feeOnOutput,feeBps:atlasBps,adaptive:trained.length>=2,reason:''}
}
export function verifySigned(encoded, tx, wallet) {
  assert(typeof encoded === 'string' && encoded.length <= 1700)
  const signed = VersionedTransaction.deserialize(b64(encoded))
  assert(signed.signatures.length===1 && signed.message.staticAccountKeys[0].equals(key(wallet)))
  const message = tx.message.serialize()
  assert(Buffer.from(message).equals(signed.message.serialize()))
  const pub = createPublicKey({key:Buffer.concat([Buffer.from('302a300506032b6570032100','hex'),
    key(wallet).toBuffer()]),format:'der',type:'spki'})
  assert(verify(null,message,pub,signed.signatures[0]))
  return signed.serialize()
}
export async function feeAvailability(connection,from,recipient,fee) {
  if (from.mint===SOL) {
    const account=await connection.getAccountInfo(recipient)
    if(account) return account.owner.equals(SystemProgram.programId) && !account.executable ? '' : 'SOL fee recipient unavailable'
    const minimum=await connection.getMinimumBalanceForRentExemption(0)
    return minimum>0 && fee>=BigInt(minimum) ? '' : 'Preview only · SOL fee account inactive'
  }
  const address=ata(from,recipient)
  const state=await connection.getAccountInfo(address)
  if (!state) return from.mint === USDC ? 'Preview only · USDC fee account missing' : 'Preview only · token fee account missing'
  const token=unpackAccount(address,state,from.program)
  return token.owner.equals(recipient) && token.mint.equals(key(from.mint)) &&
    token.isInitialized && !token.isFrozen ? '' : 'Preview only · token fee account unavailable'
}

async function getQuote(ctx) {
  const {body,wallet,actor,fail,db}=ctx
  const plan=body.plan?planFor(ctx,body.plan):null
  const {inputMint, outputMint, amount, slippageBps=50} = plan||body
  if (plan && ['inputMint','outputMint','amount','slippageBps'].some(k=>Object.hasOwn(body,k) && body[k]!==plan[k])) {
    fail(409,'Order changed. Review it again.')
  }
  const privateRelay=body.privateRelay===true
  if (!validAddress(inputMint) || !validAddress(outputMint) || inputMint===outputMint ||
    !Number.isInteger(slippageBps) || slippageBps<1 || slippageBps>300) {
    fail(400,'Invalid Solana pair or slippage')
  }
  const connection = rpc()
  const [from,to] = await Promise.all([inputMint,outputMint].map(m=>mintInfo(connection,m)))
    .catch(()=>fail(422,'Mint unavailable on Solana mainnet'))
  let order
  try { order = size(amount,from.decimals) } catch(e) { fail(400,e.message) }
  const expires = Date.now()+ttl
  const feeOnOutput=outputFee(inputMint,outputMint)
  const currency=feeOnOutput?to:from
  if(feeOnOutput)order.routed=order.input
  const params = {inputMint,outputMint,amount:String(order.routed),slippageBps}
  const direct=from.program.equals(TOKEN_PROGRAM_ID)&&to.program.equals(TOKEN_PROGRAM_ID)?connection:null
  const [full,split]=await Promise.all([quotes(params,wallet,direct),body.split===true?splitQuote(params,wallet).catch(()=>null):null])
  const candidates=[...full,split].filter(Boolean).map(r=>net(r,feeOnOutput,order.fee)).filter(Boolean)
  if(plan?.target){
    const minimum=units(plan.target,to.decimals)
    for(let i=candidates.length-1;i>=0;i--)if(candidates[i].floor<minimum)candidates.splice(i,1)
    if(!candidates.length)fail(409,'Minimum receive not met')
  }
  if (!candidates.length) fail(503,'No live routes available')
  let reason = !enabled() ? 'Preview only · Execution disabled' : !wallet ? 'Preview only · Wallet required for simulation' :
    body.preview===true ? 'Preview only' :
    wallet===process.env.ATLAS_FEE_WALLET ? 'Preview only · Fee recipient cannot trade' :
    !from.program.equals(TOKEN_PROGRAM_ID) || !to.program.equals(TOKEN_PROGRAM_ID) ?
      'Token-2022 · preview only' : ''
  const recipientAddress = process.env.ATLAS_FEE_WALLET
  if (enabled() && from.program.equals(TOKEN_PROGRAM_ID) && to.program.equals(TOKEN_PROGRAM_ID)) {
    const issue=await feeAvailability(connection,currency,key(recipientAddress),candidates.reduce((min,r)=>r.fee<min?r.fee:min,candidates[0].fee))
      .catch(()=> 'Preview only · fee account unverified')
    if(issue)reason=issue
  }
  if (!reason) {
    try {
      const [genesis, {blockhash}] = await Promise.all([connection.getGenesisHash(),connection.getLatestBlockhash()])
      assert(genesis===mainnetGenesis && wallet!==recipientAddress)
      await Promise.allSettled(candidates.map(async route=>{
        assert(route.impact!==null && route.impact<=5)
        route.ready = await build(route, {
          ...order,fee:route.fee,feeOnOutput,from,to,wallet:key(wallet),recipient:key(recipientAddress),connection,blockhash
        })
      }))
      if (!candidates.some(c=>c.ready)) reason = 'No route passed mainnet checks'
    } catch { reason = 'Mainnet verification unavailable' }
  }
  if (Date.now()>=expires) fail(409,'Quote expired')
  const model=learn(db,params,candidates,body.adaptive===true)
  const sorted = rank(candidates)
  const routes = sorted.map(r=>({
    split:!!r.legs,provider:r.provider,output:format(r.output,to.decimals),minimum:format(r.floor,to.decimals),
    forecast:r.forecast?format(r.forecast,to.decimals):undefined,impact:r.impact,hops:r.hops,verified:!!r.ready
  }))
  const best = sorted[0]
  const next = sorted.slice(1).filter(r=>!!r.ready===!!best.ready).reduce((n,r)=>!n||r.output>n.output?r:n,null)
  const tradeoff=next && next.output>best.output ? format(next.output-best.output,to.decimals):undefined
  const edge = next && !tradeoff ? format(best.output-next.output,to.decimals) : null
  const token = body.preview===true ? undefined : randomUUID()
  for (const [id,p] of pending) if (p.expires<=Date.now()) pending.delete(id)
  if (pending.size>=500) pending.delete(pending.keys().next().value)
  if(token){
    pending.set(token, {plan,privateRelay,feeOnOutput,actor, wallet, expires, tx:best.ready?.tx, recipientAddress, routes, edge, tradeoff, slippageBps})
  if(ctx.checkpoint){
    const proposal=pending.get(token)
    db.prepare('DELETE FROM proposals WHERE expires<=?').run(Date.now())
    db.prepare('INSERT INTO proposals VALUES(?,?,?)').run(token,expires,JSON.stringify({...proposal,tx:proposal.tx ? Buffer.from(proposal.tx.serialize()).toString('base64'):null}))
    pending.delete(token)
  }
  }
  return {
    chain:'solana-mainnet',inputMint,outputMint,amount,planId:plan?.id||'',
    feeMint:currency.mint,payer:best.ready?wallet:undefined,
    privateRelay,feeOnOutput,model,tradeoff,routes,edge,token,expires,reason,slippageBps,feeBps:atlasBps,
    fee:format(best.fee,currency.decimals),routed:format(order.routed,from.decimals),
    gasSOL:best.ready?.gas,rentSOL:best.ready?.rent,
    feeWallet:best.ready?recipientAddress:undefined,
    transaction:best.ready ? Buffer.from(best.ready.tx.serialize()).toString('base64') : undefined
  }
}

export function base58(bytes){
 const digits='123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'
 let n=BigInt('0x'+Buffer.from(bytes).toString('hex')),s=''
 while(n){s=digits[Number(n%58n)]+s;n/=58n}
 for(const x of bytes){if(x)break;s='1'+s}
 return s
}

export async function handle(ctx) {
  const {path,method,actor,wallet,body,fail,cg,q,ai}=ctx
  if(method==='GET' && path==='/swap/readiness')return readiness(ctx)
  if(method==='POST' && path==='/swap/status')return receiptStatus(ctx)
  if(method==='POST' && path==='/swap/reconcile')return reconcileWalletSwap(ctx)
  if (method==='GET' && path==='/swap/assets') {
    const term=String(q.q||'').trim()
    if(!term || term.length>64)fail(400,'Invalid token')
    const headers=process.env.JUPITER_API_KEY?{'x-api-key':process.env.JUPITER_API_KEY}:{}
    const list=await fetchJson('https://api.jup.ag/tokens/v2/search?'+new URLSearchParams({query:term}),{headers}).catch(()=>null)
    if(!Array.isArray(list))fail(503,'Token search unavailable')
    const exact=validAddress(term)
    const items=list.filter(x=>validAddress(x.id)&&(!exact||term===x.id)&&!x.audit?.isSus)
        .sort((a,b)=>Number(!!b.isVerified)-Number(!!a.isVerified))
        .slice(0,12).map(x=>({mint:x.id,symbol:String(x.symbol||'').replace(/[^a-zA-Z0-9$._-]/g,'').slice(0,12),name:String(x.name||'').slice(0,55),image:imageOf(x),verified:x.isVerified===true}))
    return {items}
  }
  if (method==='GET' && path==='/swap/mint') {
    if (!/^[a-zA-Z0-9._-]{1,100}$/.test(q.id||'')) fail(400,'Invalid coin ID')
    const mint = (await cg('/coins/'+q.id,{tickers:false,market_data:false,community_data:false,developer_data:false},3600))?.platforms?.solana
    if (!validAddress(mint)) fail(422,'No Solana market')
    return {mint}
  }
  if (method!=='POST') return
  if (path==='/swap/quote') return getQuote(ctx)
  if (path!=='/swap/submit' && path!=='/swap/insight') return
  let p = pending.get(body.token)
  if(ctx.checkpoint){
    const row=ctx.db.prepare('SELECT data FROM proposals WHERE id=? AND expires>?').get(String(body.token),Date.now())
    p=row?JSON.parse(row.data):undefined
    if(p?.tx)p.tx=VersionedTransaction.deserialize(Buffer.from(p.tx,'base64'))
  }
  if (!p || p.expires<=Date.now() || actor!==p.actor || wallet!==p.wallet) fail(409,'Quote expired')
  if (path==='/swap/insight') {
    const {routes,edge,tradeoff,slippageBps}=p
    const text = await ai('Explain the ranked Solana quotes in at most two short sentences. First route is selected. Verified means simulation passed. State any missing verification. Edge is extra output tokens vs next comparable quote, impact is percent. Forecast is an estimate from simulation shortfalls. Tradeoff is how far below the top quote. All quotes include the Atlas fee. Do not predict prices, recommend trades or promise savings.',{routes,edge,tradeoff,slippageBps})
      .catch(()=>{
        const best=routes[0]
        const comparison=tradeoff?'ranks first by estimated output, '+tradeoff+' below the highest quote':
          edge && edge!=='0'?'quotes '+edge+' more output tokens than the next comparable route':
          edge==='0'?'ties on quoted output':'is the only comparable route'
        return best.provider+' '+comparison+'. The 0.10% fee is included. '+(best.verified?'Simulation passed.':'Quote only, without a verified simulation.')
      })
    return {text}
  }
  if (!enabled() || !wallet || !p.tx || p.recipientAddress!==process.env.ATLAS_FEE_WALLET) fail(403,'Swap execution disabled')
  let bytes
  try { bytes=verifySigned(body.signed,p.tx,wallet) } catch { fail(400,'Wallet signature or transaction mismatch') }
  const connection = rpc()
  const signed=VersionedTransaction.deserialize(bytes)
  const expected=base58(signed.signatures[0])
  claim(ctx,p.plan,expected)
  pending.delete(body.token)
  if(ctx.checkpoint){
    ctx.db.prepare('DELETE FROM proposals WHERE id=?').run(body.token)
    await ctx.checkpoint()
    if(p.expires<=Date.now())fail(409,'Quote expired')
  }
  let signature
  try{
    if(p.privateRelay){
      // Only the signed, previously simulated message is sent to Jito. Never fall back to a public RPC.
      const response=await fetchJson('https://mainnet.block-engine.jito.wtf/api/v1/transactions',{
        method:'POST',headers:{'content-type':'application/json'},
        body:JSON.stringify({jsonrpc:'2.0',id:1,method:'sendTransaction',params:[Buffer.from(bytes).toString('base64'),{encoding:'base64'}]})
      })
      signature=response.result
    }else signature=await connection.sendRawTransaction(bytes,{skipPreflight:false,preflightCommitment:'confirmed',maxRetries:2})
    assert(signature===expected)
  }catch{
    complete(ctx,p.plan,'Uncertain',expected)
    return {signature:expected,status:'Submission uncertain'}
  }
  let status='Submitted'
  try {
    for (let i=0;i<5;i++) {
      await new Promise(resolve=>setTimeout(resolve,750))
      const res=(await connection.getSignatureStatus(signature)).value
      if (['confirmed','finalized'].includes(res?.confirmationStatus)) { status=res.err?'Failed':'Confirmed'; break }
    }
  } catch { /* Submitted but not yet verified. Never auto-resubmit. */ }
  complete(ctx,p.plan,status,signature)
  return {signature,status}
}
