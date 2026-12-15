import {setTimeout as sleep} from 'node:timers/promises'

// A version mismatch is the only failure that guarantees the write was
// rejected. Do not replay ambiguous timeouts, business 409s, or checkpoints.
export class SnapshotConflict extends Error{
 constructor(){super('Another update was saved. Retry.');this.status=409}
}
// Only these short, idempotent updates use the instance-local retry queue.
// All installations share one Blob object, so a device-specific queue would
// still let retries overwrite each other's versions. The ETag remains mandatory.
const quickWrites=new Set(['POST /watchlist','POST /notifications/priority'])
const replayable=new Set([
 ...quickWrites,'GET /portfolio','GET /alerts',
 'POST /alerts/evaluate','POST /notifications/check','POST /notices'
])
let tail=Promise.resolve(),waiting=0
async function serializedRetry(run){
 // Avoid retaining unbounded requests and open temporary databases while
 // waiting for a slow Blob operation. Excess work surfaces the original 409.
 if(waiting>=32)throw new SnapshotConflict()
 const queuedAt=Date.now()
 waiting++
 const attempt=tail.then(()=>{
   if(Date.now()-queuedAt>8000)throw new SnapshotConflict()
   return run()
 })
 tail=attempt.then(()=>{},()=>{})
 try{return await attempt}finally{waiting--}
}
export async function withFreshSnapshot(method,path,run){
 const action=method+' '+path
 const attempts=replayable.has(action)?3:1
 for(let i=0;i<attempts;i++){
   try{return await (i>0&&quickWrites.has(action)?serializedRetry(run):run())}
   catch(error){
     if(!(error instanceof SnapshotConflict)||i+1>=attempts)throw error
     await sleep((20+Math.random()*60)*(1<<i))
   }
 }
}
