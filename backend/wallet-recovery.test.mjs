import test from 'node:test'
import assert from 'node:assert/strict'
import {createHash} from 'node:crypto'
import {createRequire} from 'node:module'
import {reconcileWalletSwap,base58,SOL} from './swap.mjs'
const {Keypair,TransactionMessage}=createRequire(new URL('./swap-lib/package.json',import.meta.url))('@solana/web3.js')
const payer=Keypair.generate().publicKey
const message=new TransactionMessage({payerKey:payer,recentBlockhash:String(Keypair.generate().publicKey),instructions:[]}).compileToV0Message()
const signature=base58(Buffer.alloc(64,3))
const digest=createHash('sha256').update(message.serialize()).digest('hex')
const tx={transaction:{message,signatures:[signature]},meta:{err:null,fee:5000,preBalances:[9000],postBalances:[11000]}}
const fail=(status,reason)=>{throw Object.assign(Error(reason),{status})}
const request=(opts={},rpc={})=>reconcileWalletSwap({body:{wallet:payer.toBase58(),signature,digest,outputMint:SOL,...opts},fail},{
 getTransaction:async id=>id===signature?tx:null,...rpc
})
test('wallet callback is reconciled only with its exact message, signature and payer',async()=>{
 const r=await request()
 assert.equal(r.status,'Confirmed')
 assert.equal(r.received,'0.000007')
 assert.equal(r.signature,signature)
 assert.equal(r.digest,digest)
 for(const override of [{digest:'0'.repeat(64)},{wallet:SOL},{signature:base58(Buffer.alloc(64,6))}]){
   assert.deepEqual(await request(override,{getTransaction:async()=>tx}),{status:'Unknown'})
 }
 const failed=await request({},{getTransaction:async()=>({...tx,meta:{...tx.meta,err:{InstructionError:[2,'Custom']}}})})
 assert.equal(failed.status,'Failed')
 assert.equal(failed.received,undefined)
})
test('missing wallet callback uses bounded, read-only recovery and ignores unrelated signatures',async()=>{
 let searched=false
 const getSignaturesForAddress=async(owner,opts,commitment)=>{
   assert.ok(owner.equals(payer))
   assert.equal(opts.limit,5)
   assert.equal(commitment,'confirmed')
   searched=true
   return [{signature:base58(Buffer.alloc(64,1))},{signature}]
 }
 assert.equal((await request({signature:''},{getSignaturesForAddress})).signature,signature)
 assert.ok(searched)
 assert.equal((await request({signature:''},{getSignaturesForAddress:async()=>[]})).status,'Unknown')
 await assert.rejects(request({signature:''},{getSignaturesForAddress:async()=>{throw Error()}}),{status:503})
})
test('invalid receipt inputs fail before RPC access',async()=>{
 for(const opts of [{signature:'junk'},{wallet:'junk'},{digest:'0'.repeat(63)},{outputMint:'bad'}]){
   await assert.rejects(request(opts),{status:400})
 }
})
