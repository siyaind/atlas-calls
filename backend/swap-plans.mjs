export function init(db){
 db.exec(`CREATE TABLE IF NOT EXISTS swap_plans(
 device TEXT, id TEXT PRIMARY KEY, inputMint TEXT, outputMint TEXT, amount TEXT, target TEXT,
 cadence INTEGER, due INTEGER, slippageBps INTEGER, triggered INTEGER DEFAULT 0,
 status TEXT DEFAULT 'Active', created INTEGER, signature TEXT
 )`)
}
export function planFor(ctx,id){
 if(typeof id!=='string'||!id)ctx.fail(400,'Missing order')
 const x=ctx.db.prepare("SELECT * FROM swap_plans WHERE device=? AND id=? AND status='Active'").get(ctx.device,id)
 if(!x)ctx.fail(409,'Order inactive')
 if(x.due>Date.now())ctx.fail(409,'Order not due')
 return x
}
export function claim(ctx,x,signature=null){
 if(!x)return
 const result=ctx.db.prepare("UPDATE swap_plans SET status='Pending',signature=? WHERE device=? AND id=? AND due=? AND status='Active'").run(signature,ctx.device,x.id,x.due)
 if(!result.changes)ctx.fail(409,'Order changed')
}
export function complete(ctx,x,status,signature){
 if(!x)return
 const next=status==='Confirmed'&&x.cadence>0
 const due=next?x.due+x.cadence*(1+Math.floor((Date.now()-x.due)/x.cadence)):x.due
 ctx.db.prepare("UPDATE swap_plans SET triggered=0,due=?,status=?,signature=? WHERE device=? AND id=? AND status IN ('Pending','Uncertain','Submitted') AND due=? AND (signature IS NULL OR signature=?)")
  .run(due,next?'Active':status,signature,ctx.device,x.id,x.due,signature)
}
