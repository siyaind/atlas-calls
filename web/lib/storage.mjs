import {setTimeout as sleep} from 'node:timers/promises'

// A version mismatch is the only failure that guarantees the write was
// rejected. Do not replay ambiguous timeouts, business 409s, or checkpoints.
export class SnapshotConflict extends Error{
 constructor(){super('Another update was saved. Retry.');this.status=409}
}
// Only cheap local changes may share a writer. Every item retains its own
// installation context and must finish validation before the shared commit.
const quickWrites=new Set(['POST /watchlist','POST /notifications/priority'])
const replayable=new Set([
 ...quickWrites,'GET /portfolio','GET /alerts',
 'POST /alerts/evaluate','POST /notifications/check','POST /notices'
])
export function batchable(method,path,body,token){
 return !token&&quickWrites.has(method+' '+path)&&
    (path!=='/watchlist'||body.watched===true)
}

const queue=[]
let draining=false
function busy(){return Object.assign(Error('Storage is busy. Try again later.'),{status:503})}
async function drain(){
 // One brief collection window per burst. Jobs behind an in-flight upload
 // are immediately available to the next batch.
 await sleep(3)
 while(queue.length){
   const batch=queue.splice(0,16).filter(job=>{
     if(Date.now()-job.queuedAt<=4000)return true
     job.reject(busy())
     return false
   })
   if(!batch.length)continue
   try{
     const results=await batch[0].commit(batch.map(job=>job.apply))
     for(const [i,job] of batch.entries()){
       const result=results[i]
       if(result.error)job.reject(result.error)
       else job.resolve(result.value)
     }
   }catch(error){for(const job of batch)job.reject(error)}
 }
 draining=false
}
export function shortWrite(apply,commit){
 if(queue.length>=128)return Promise.reject(busy())
 return new Promise((resolve,reject)=>{
   queue.push({apply,commit,resolve,reject,queuedAt:Date.now()})
   if(!draining){draining=true;void drain()}
 })
}
export async function applyBatch(db,changes){
 const results=[]
 db.exec('BEGIN IMMEDIATE')
 try{
   for(const apply of changes){
     db.exec('SAVEPOINT one_installation')
     try{
       const value=await apply(db)
       if(value===undefined)throw Error('Invalid local mutation')
       results.push({value})
     }catch(error){
       db.exec('ROLLBACK TO one_installation')
       // Only validation failures affect a single item. On a DB failure
       // roll back the entire batch and acknowledge no changes.
       if(!(error.status>=400&&error.status<500))throw error
       results.push({error})
     }
     db.exec('RELEASE one_installation')
   }
   db.exec('COMMIT')
   return results
 }catch(error){db.exec('ROLLBACK');throw error}
}

const downloads=new Map()
// Reuse only the bytes of an outstanding read. Drop the promise before
// returning, including on failure. No SQLite connection or response is shared.
export function sharedRead(store,read){
 if(!downloads.has(store)){
   const pending=Promise.resolve().then(read).finally(()=>{
     if(downloads.get(store)===pending)downloads.delete(store)
   })
   downloads.set(store,pending)
 }
 return downloads.get(store)
}
export function invalidateRead(store){downloads.delete(store)}

export async function withFreshSnapshot(method,path,run,options={}){
 const action=method+' '+path
 const attempts=replayable.has(action)&&options.replay!==false?3:1
 for(let i=0;i<attempts;i++){
   try{return await run()}
   catch(error){
     if(!(error instanceof SnapshotConflict)||i+1>=attempts)throw error
     await sleep((20+Math.random()*60)*(1<<i))
   }
 }
}
