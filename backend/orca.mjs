// Quote standard Orca pools from on-chain accounts. No external transaction
// payloads, custody or signing keys are needed by this adapter.
import {createRequire} from 'node:module'
import assert from 'node:assert/strict'
const require=createRequire(new URL('./swap-lib/package.json',import.meta.url))
const spacings=[1,2,4,8,16,32,64,128,256,32896]
const sdk=()=>require('@orca-so/whirlpools-sdk')

export function orcaImpact(amount,output,sqrtPrice,aToB){
  // Square the Q64.64 price in raw token units before applying the direction.
  const price=sqrtPrice*sqrtPrice, scale=1n<<128n
  const fair=amount*(aToB?price:scale)
  const got=output*(aToB?scale:price)
  assert(fair>0n&&got>0n)
  return Number(((fair>got?fair-got:got-fair)*100000000n+fair-1n)/fair)/1e6
}

export async function orcaQuote(connection,params){
  const {ORCA_WHIRLPOOL_PROGRAM_ID:id,ORCA_WHIRLPOOLS_CONFIG:config,
    PDAUtil,ParsableWhirlpool,SwapUtils,buildDefaultAccountFetcher,
    swapQuoteWithParams,NO_TOKEN_EXTENSION_CONTEXT}=sdk()
  const {BN}=require('@coral-xyz/anchor')
  const {Percentage}=require('@orca-so/common-sdk')
  const {PublicKey}=require('@solana/web3.js')
  const input=new PublicKey(params.inputMint),outputMint=new PublicKey(params.outputMint)
  const aToB=Buffer.compare(input.toBuffer(),outputMint.toBuffer())<0
  const [a,b]=aToB?[input,outputMint]:[outputMint,input]
  const keys=spacings.map(s=>PDAUtil.getWhirlpool(id,config,a,b,s).publicKey)
  const infos=await connection.getMultipleAccountsInfo(keys)
  const pools=[]
  for(const [i,account] of infos.entries()){
    if(!account?.owner.equals(id))continue
    const whirlpoolAddress=keys[i]
    const data=ParsableWhirlpool.parse(whirlpoolAddress,account)
    if(!data||!data.tokenMintA.equals(a)||!data.tokenMintB.equals(b)||
       data.tickSpacing!==spacings[i]||!data.whirlpoolsConfig.equals(config)||data.liquidity.isZero())continue
    pools.push({data,whirlpoolAddress,tickCurrentIndex:data.tickCurrentIndex,tickSpacing:data.tickSpacing,aToB})
  }
  if(!pools.length)return null
  const ticks=await SwapUtils.getBatchTickArrays(id,buildDefaultAccountFetcher(connection),pools)
  const amount=BigInt(params.amount),bps=params.slippageBps
  let best=null
  for(const [i,pool] of pools.entries()){
    try{
      const q=swapQuoteWithParams({whirlpoolData:pool.data,tokenAmount:new BN(params.amount),
        amountSpecifiedIsInput:true,otherAmountThreshold:new BN(0),aToB,
        sqrtPriceLimit:SwapUtils.getDefaultSqrtPriceLimit(aToB),tickArrays:ticks[i],
        oracleData:null,tokenExtensionCtx:NO_TOKEN_EXTENSION_CONTEXT},Percentage.fromFraction(bps,10000))
      const output=BigInt(q.estimatedAmountOut.toString())
      if(BigInt(q.estimatedAmountIn.toString())!==amount||output<1n)continue
      const floor=output*(10000n-BigInt(bps))/10000n
      if(!floor||best&&output<=best.output)continue
      const impact=orcaImpact(amount,output,BigInt(pool.data.sqrtPrice.toString()),aToB)
      best={provider:'Orca',output,floor,impact,hops:1,raw:{pool,q}}
    }catch{ /* Insufficient tick coverage or liquidity in this pool. */ }
  }
  return best
}

export function orcaInstructions(route,c){
  const {WhirlpoolContext,WhirlpoolIx,ORCA_WHIRLPOOL_PROGRAM_ID:id,PDAUtil}=sdk()
  const {BN}=require('@coral-xyz/anchor')
  const {SystemProgram}=require('@solana/web3.js')
  const {getAssociatedTokenAddressSync,createAssociatedTokenAccountIdempotentInstruction,
    NATIVE_MINT,createSyncNativeInstruction,createCloseAccountInstruction,TOKEN_PROGRAM_ID}=require('@solana/spl-token')
  const {wallet,from,to,connection}=c
  const {pool:{data,whirlpoolAddress:whirlpool},q}=route.raw
  const input=q.aToB?data.tokenMintA:data.tokenMintB, output=q.aToB?data.tokenMintB:data.tokenMintA
  assert(from.program.equals(TOKEN_PROGRAM_ID)&&to.program.equals(TOKEN_PROGRAM_ID))
  assert(String(input)===from.mint&&String(output)===to.mint)
  assert(q.amountSpecifiedIsInput&&BigInt(q.amount.toString())===c.routed)
  const ctx=WhirlpoolContext.from(connection,{publicKey:wallet})
  const ata=m=>getAssociatedTokenAddressSync(m,wallet)
  const create=m=>createAssociatedTokenAccountIdempotentInstruction(wallet,ata(m),wallet,m)
  const instructions=[create(output)]
  if(input.equals(NATIVE_MINT))instructions.push(create(input),SystemProgram.transfer({
    fromPubkey:wallet,toPubkey:ata(input),lamports:c.routed}),createSyncNativeInstruction(ata(input)))
  const threshold=route.floor+(c.feeOnOutput?c.fee:0n)
  assert(threshold>0n&&threshold<=BigInt(q.estimatedAmountOut.toString()))
  const built=WhirlpoolIx.swapIx(ctx.program,{...q,otherAmountThreshold:new BN(String(threshold)),
    whirlpool,oracle:PDAUtil.getOracle(id,whirlpool).publicKey,tokenAuthority:wallet,
    tokenOwnerAccountA:ata(data.tokenMintA),tokenVaultA:data.tokenVaultA,
    tokenOwnerAccountB:ata(data.tokenMintB),tokenVaultB:data.tokenVaultB})
  assert(built.instructions.length===1&&built.instructions[0].programId.equals(id))
  instructions.push(...built.instructions)
  if(input.equals(NATIVE_MINT)||output.equals(NATIVE_MINT))
    instructions.push(createCloseAccountInstruction(ata(NATIVE_MINT),wallet,wallet))
  return {instructions,tables:[]}
}

export function orcaProgram(){return String(sdk().ORCA_WHIRLPOOL_PROGRAM_ID)}
