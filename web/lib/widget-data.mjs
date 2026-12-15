const value=x=>x!=null&&x!==''&&Number.isFinite(Number(x))?Number(x):null
const validAddress=(network,s)=>typeof s==='string'&&(network==='solana'?/^[1-9A-HJ-NP-Za-km-z]{32,44}$/:/^0x[0-9a-f]{40}$/i).test(s)

// Address identity is case-sensitive on Solana. Never use a ticker to identify an asset.
export async function walletSwaps(ctx,network,positions,rows){
 const key=a=>network==='solana'?a:a.toLowerCase()
 const names=new Map()
 function register(address,symbol){
  if(validAddress(network,address)&&typeof symbol==='string'&&symbol)names.set(key(address),symbol.slice(0,24))
 }
 for(const {asset} of positions) register(asset?.address,asset?.symbol)
 const trades=rows.slice(0,10).flatMap(x=>x?.attributes?[x.attributes]:[])
 const unknown=[...new Set(trades.flatMap(t=>[t.from_token_address,t.to_token_address])
  .filter(a=>validAddress(network,a)&&!names.has(key(a))))]
 if(unknown.length){
  try{
   const meta=await ctx.cg('/onchain/networks/'+network+'/tokens/multi/'+unknown.join(','),{},3600)
   for(const x of meta.data)register(x.attributes?.address,x.attributes?.symbol)
  }catch{/* Transactions remain useful with addresses when metadata is unavailable. */}
 }
 function token(address,amount){
  if(!validAddress(network,address))return null
  return {address,symbol:names.get(key(address))||'',amount:value(amount)}
 }
 return trades.map(t=>({dex:t.pool_dex||'',side:t.kind||'',value:value(t.volume_in_usd),time:t.block_timestamp||'',
   hash:t.tx_hash||'',index:t.tx_index??null,from:token(t.from_token_address,t.from_token_amount),to:token(t.to_token_address,t.to_token_amount)}))
}

export {upcomingUnlocks,unlockRows} from './unlocks.mjs'
