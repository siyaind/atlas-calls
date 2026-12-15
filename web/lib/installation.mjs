// These are explicit export fields. Never select * from credentials, sessions,
// challenges, push profiles, or signed transactions. Ownership is the
// installation capability, never a wallet inferred from a current session.
const data=[
 ['daily_assets','asset,watched,quantity'],
 ['daily_wallet','address'],['daily_evm','address'],
 ['portfolio_values','scope,observed,amount'],
 ['portfolio_snapshots','scope,observed,holdings,prior_at,prior'],
 ['daily_alert','asset,direction,target,active,inside,checked,last'],
 ['daily_event','asset,direction,target,price,at'],
 ['intel_wallet','network,address,added'],
 ['intel_whales','network,address,symbol,minimum,since'],
 ['intel_seen','network,address,at'],
 ['rwa_rules','rwa,token,threshold,inside'],
 ['finance_pools','pool'],
 ['finance_entries','day,kind,asset,amount,usd,fee,source,reference','owner','local:'],
 ['finance_snapshots','venue,balances,updated','owner','csv:'],
 ['swap_plans','inputMint,outputMint,amount,target,cadence,due,slippageBps,status,created'],
 ['inbox_profiles','prefs,checked,modified'],
 ['inbox_priority','coins,wallets'],
 ['inbox_items','at,item'],
 ['notices','title,body,at'],
 // Erase only, never exported.
 ['sessions'],['calls_challenges'],['call_reviews']
]
const json=new Set(['asset','holdings','prior','balances','prefs','item'])
function decode(row){
 for(const field of json)if(typeof row[field]==='string'){
   try{row[field]=JSON.parse(row[field])}catch{/* Some asset names are plain text. */}
 }
 return row
}

export function handle({path,method,body,device,db,fail}){
 if(method!=='POST'||!['/installation/export','/installation/erase'].includes(path))return
 if(!/^[a-zA-Z0-9_-]{20,128}$/.test(device||''))fail(401,'Installation required')
 const erase=path==='/installation/erase'
 if(erase&&body?.confirm!=='ERASE')fail(400,'Explicit erase confirmation required')
 const records={}
 const tables=new Set(db.prepare("SELECT name FROM sqlite_schema WHERE type='table'").all().map(row=>row.name))
 db.exec('SAVEPOINT installation')
 try{
   for(const [table,fields,key='device',prefix=''] of data){
     if(!tables.has(table))continue
     const filter=' FROM '+table+' WHERE '+key+'=?'
     if(erase)db.prepare('DELETE'+filter).run(prefix+device)
     else if(fields)records[table]=db.prepare('SELECT '+fields+filter).all(prefix+device).map(decode)
   }
   if(erase&&tables.has('proposals')){
     db.prepare("DELETE FROM proposals WHERE json_valid(data) AND json_extract(data,'$.actor')=?").run('device:'+device)
   }
   db.exec('RELEASE installation')
 }catch(error){
   db.exec('ROLLBACK TO installation; RELEASE installation')
   throw error
 }
 return erase?{ok:true}:{scope:'installation',exportedAt:new Date().toISOString(),records}
}
