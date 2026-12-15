import {complete} from './swap-plans.mjs'
import {randomUUID} from 'node:crypto'
import {rpc, pair, size, validAddress, marketFloor, SOL, USDC, format} from './swap.mjs'
export {init} from './swap-plans.mjs'

const DAY=86400000
const short=s=>s===SOL?'SOL':s===USDC?'USDC':s.slice(0,4)+'…'+s.slice(-4)
const list=({db,device})=>db.prepare('SELECT id,inputMint,outputMint,amount,target,cadence,due,slippageBps,triggered,status,signature FROM swap_plans WHERE device=? ORDER BY created DESC').all(device)

async function reconcile(ctx){
 const pending=list(ctx).filter(x=>['Submitted','Pending','Uncertain'].includes(x.status)&&x.signature)
 if(!pending.length)return true
 const result=await rpc().getSignatureStatuses(pending.map(x=>x.signature),{searchTransactionHistory:true}).catch(()=>null)
 if(result?.value?.length!==pending.length)return false
 for(const [i,res] of result.value.entries()){
   if(!['confirmed','finalized'].includes(res?.confirmationStatus))continue
   complete(ctx,pending[i],res.err?'Failed':'Confirmed',pending[i].signature)
 }
 return true
}
export async function checkOrders(ctx){
 const reconciled=await reconcile(ctx)
 const now=Date.now()
 const results=await Promise.allSettled(list(ctx).filter(x=>x.status==='Active'&&x.due<=now).map(async x=>{
  const hit=x.cadence>0||await marketFloor(x)
  if(hit===!!x.triggered)return
  const changed=ctx.db.prepare("UPDATE swap_plans SET triggered=? WHERE device=? AND id=? AND status='Active' AND triggered=? AND due=?")
    .run(+hit,ctx.device,x.id,x.triggered,x.due)
  if(hit&&changed.changes)return {kind:'order',orderId:x.id,title:x.cadence?'Recurring swap reminder':'Target quote reached',
    body:x.amount+' '+short(x.inputMint)+' → '+short(x.outputMint)+' · Approval required'}
 }))
 const events=results.map(r=>r.value).filter(Boolean)
 if(!reconciled||results.some(r=>r.status==='rejected'))events.partial=true
 return events
}

const chains={
 Base:[8453,'0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913'],
 Ethereum:[1,'0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48'],
 Arbitrum:[42161,'0xaf88d065e77c8cC2239327C5EDb3A432268e5831']
}
async function bridge({body,fail}){
 if(!Object.hasOwn(chains,body.chain))fail(400,'Unsupported destination')
 const [toChainId,toTokenAddress]=chains[body.chain]
 let order
 try{order=size(body.amount,6)}catch{fail(400,'Invalid USDC amount')}
 const fromChainId=1151111081099710
 const fromAmount=String(order.routed)
 const res=await fetch('https://li.quest/v1/advanced/routes',{method:'POST',redirect:'error',signal:AbortSignal.timeout(10000),
  headers:{'content-type':'application/json'},body:JSON.stringify({fromChainId,toChainId,fromAmount,
    fromTokenAddress:USDC,toTokenAddress,options:{slippage:0.005}})}).catch(()=>null)
 if(!res?.ok)fail(503,'Bridge routes unavailable')
 const raw=await res.json()
 const routes=(raw.routes||[]).filter(x=>x.fromChainId===fromChainId&&x.toChainId===toChainId&&
   x.fromToken?.address===USDC&&x.toToken?.address?.toLowerCase()===toTokenAddress.toLowerCase()&&
   x.fromAmount===fromAmount&&x.toToken.decimals===6&&x.steps?.length&&
   /^\d{1,22}$/.test(x.toAmount)&&/^\d{1,22}$/.test(x.toAmountMin)&&
   BigInt(x.toAmount)>=BigInt(x.toAmountMin)&&BigInt(x.toAmountMin)>0n)
 .sort((a,b)=>Number(BigInt(b.toAmount)-BigInt(a.toAmount))).slice(0,6)
 .map(x=>({via:x.steps.map(s=>String(s.tool).slice(0,25)).join(' + '),output:format(BigInt(x.toAmount),6),
   minimum:format(BigInt(x.toAmountMin),6),gas:x.gasCostUSD||null}))
 if(!routes.length)fail(422,'No matching USDC routes')
 return {routes,fee:format(order.fee,6),expires:Date.now()+30000}
}

export async function handle(ctx){
 const {db,device,body,path,method,fail}=ctx
 if(path==='/swap/bridge'&&method==='POST')return bridge(ctx)
 if(path!=='/orders')return
 if(method==='GET'){
  const reconciled=await reconcile(ctx)
  return {plans:list(ctx),partial:!reconciled}
 }
 if(method!=='POST')fail(405,'Invalid method')
 if(body.remove){
  db.prepare("DELETE FROM swap_plans WHERE device=? AND id=? AND status NOT IN ('Pending','Submitted','Uncertain')").run(device,body.remove)
  return {plans:list(ctx)}
 }
 const {inputMint,outputMint,amount,slippageBps,cadence,target}=body
 if(!validAddress(inputMint)||!validAddress(outputMint)||inputMint===outputMint||
    ![10,50,100].includes(slippageBps)||![0,DAY,DAY*7,DAY*30].includes(cadence))fail(400,'Invalid order')
 const [from,to]=await pair(inputMint,outputMint).catch(()=>fail(422,'Invalid pair'))
 try{size(amount,from.decimals)}catch(e){fail(400,e.message)}
 if(!cadence&&(typeof target!=='string'||!/^\d{1,20}(\.\d{1,18})?$/.test(target)||
   (target.split('.')[1]?.length||0)>to.decimals||Number(target)<=0))fail(400,'Invalid minimum receive')
 if(list(ctx).length>=8)fail(400,'Maximum eight saved orders')
 const now=Date.now()
 db.prepare('INSERT INTO swap_plans(device,id,inputMint,outputMint,amount,target,cadence,due,slippageBps,created) VALUES(?,?,?,?,?,?,?,?,?,?)')
 .run(device,randomUUID(),inputMint,outputMint,amount,cadence?'':target,cadence,now+cadence,slippageBps,now)
 return {plans:list(ctx)}
}
