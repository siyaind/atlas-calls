import { randomBytes, createHash, verify } from 'node:crypto'
import { walletKey, refreshCalls, durationLine, defaultBenchmark, forecastLine } from './calls.mjs'

const now = ctx => ctx.now?.() ?? Date.now()
const hash = token => createHash('sha256').update(token).digest('hex')
const HOUR = 3600000

export function init(db) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS community_groups (
      id TEXT PRIMARY KEY, name TEXT NOT NULL, owner TEXT NOT NULL,
      invitation TEXT UNIQUE, expires INTEGER
    );
    CREATE TABLE IF NOT EXISTS community_members (
      group_id TEXT NOT NULL REFERENCES community_groups(id) ON DELETE CASCADE,
      wallet TEXT NOT NULL, sharing_since INTEGER, after_row INTEGER,
      PRIMARY KEY(group_id,wallet)
    );
    CREATE INDEX IF NOT EXISTS community_members_wallet ON community_members(wallet);
    CREATE TABLE IF NOT EXISTS community_public (
      wallet TEXT PRIMARY KEY, name TEXT NOT NULL, since INTEGER NOT NULL, after_row INTEGER NOT NULL
    );
    CREATE TABLE IF NOT EXISTS community_follow (
      viewer TEXT NOT NULL, caller TEXT NOT NULL REFERENCES community_public(wallet) ON DELETE CASCADE,
      PRIMARY KEY(viewer,caller)
    );
  `)
}

// The wallet signs a decision, the server timestamps acceptance and scores it.
// Verify the signed fields again before including any row in a group or summary.
function verified(row, ctx) {
  try {
    const r = JSON.parse(row.record)
    const a = r.asset
    const {hours=1} = r
    if (row.id !== r.id || row.wallet !== r.wallet || r.replay ||
        !['follow','pass'].includes(r.decision) || !['SOL','USD'].includes(r.benchmark) ||
        r.dueAt !== r.createdAt + hours*HOUR || r.createdAt < r.quotedAt ||
        (r.benchmark==='USD' && r.entrySolUsd!==1) ||
        (r.benchmark==='SOL' && defaultBenchmark(a)==='USD') ||
        r.createdAt > now(ctx) || r.entryUsd <= 0 || r.entrySolUsd <= 0) return null
    const market = a.type === 'token' ? a.network+'/'+a.address : a.type+'/'+a.id
    const signed = [
      'Atlas Calls • Paper decision','No funds move. No spending access.',
      'Wallet '+r.wallet, 'Decision '+r.decision.toUpperCase()+' • '+a.symbol,
      ...(r.message.includes('\nForecast: ')?[forecastLine(r)]:[]),
      'Market '+market, ...(a.pool ? ['Pool '+a.pool] : []),
      'Reference USD '+r.entryUsd+' vs '+r.benchmark+' USD '+r.entrySolUsd,
      durationLine(hours),
      'Quote '+new Date(r.quotedAt).toISOString(), 'Nonce '+r.id, 'Expires '
    ].join('\n')
    const expiry = Date.parse(r.message.slice(signed.length))
    if (!r.message.startsWith(signed) || !Number.isFinite(expiry) || expiry <= r.createdAt ||
        !verify(null,Buffer.from(r.message),walletKey(r.wallet,ctx.fail),Buffer.from(r.signature,'base64'))) return null
    let correct = null, edgePct = null
    if (r.status === 'resolved') {
      if (r.dueAt > now(ctx) || !(r.exitUsd>0 && r.exitSolUsd>0) ||
          (r.benchmark==='USD' && r.exitSolUsd!==1) ||
          ![r.exitAt,r.exitBenchmarkAt].every(t=> Math.abs(t-r.dueAt)<=600000)) return null
      edgePct = 100*(r.exitUsd/r.entryUsd - r.exitSolUsd/r.entrySolUsd)
      if (!Number.isFinite(edgePct)) return null
      if (Math.abs(edgePct)>=1e-9) correct = r.decision==='follow' ? edgePct>0 : edgePct<0
    }
    // Do not expose other private profile or wallet data.
    return {id:r.id,wallet:r.wallet,market,symbol:a.symbol,createdAt:r.createdAt,dueAt:r.dueAt,
      decision:r.decision,benchmark:r.benchmark,hours,status:r.status,correct,edgePct,
      rankEligible:hours===1 && r.benchmark===defaultBenchmark(a),
      message:r.message,signature:r.signature}
  } catch { return null }
}

function rates(rows) {
  const scored = rows.filter(r=>r.correct!=null)
  const wins = scored.filter(r=>r.correct).length
  return {count:rows.length,wins,scored:scored.length,accuracy:scored.length?100*wins/scored.length:null}
}

function profile(records) {
  return {...rates(records),pending:records.filter(r=>r.status==='pending').length,
    unavailable:records.filter(r=>r.status==='unavailable').length,
    tied:records.filter(r=>r.status==='resolved' && r.correct===null).length,
    follow:rates(records.filter(r=>r.decision==='follow')),
    pass:rates(records.filter(r=>r.decision==='pass'))}
}

// A confidence-adjusted hit rate, discounted by the size of directional misses.
// A "pass" is a decision, not a short or an investment return.
export function reputation(records) {
  const {wins,scored:n} = rates(records)
  if (!n) return {reputation:null,downsidePp:null}
  const p = wins/n, z = 1.96
  const lower = (p + z*z/(2*n) - z*Math.sqrt((p*(1-p)+z*z/(4*n))/n))/(1+z*z/n)
  const downsidePp = Math.sqrt(records.reduce((sum,r)=>sum+
    (r.correct===false ? Math.min(100,Math.abs(r.edgePct))**2 : 0),0)/n)
  return {reputation:n<3?null:Math.round(1000*Math.max(0,lower)/(1+downsidePp/10))/10,downsidePp}
}

async function publicView(ctx) {
  const {db,wallet,q} = ctx
  // Refresh on authenticated visits only. Never serve records selected before an await.
  if (wallet) {
    const due = db.prepare(`SELECT DISTINCT c.wallet FROM calls c JOIN community_public p
      ON c.wallet=p.wallet AND c.rowid>p.after_row AND json_extract(record,'$.quotedAt')>=p.since
      WHERE json_extract(record,'$.status')<>'resolved' AND json_extract(record,'$.dueAt')<=?
      AND coalesce(json_extract(record,'$.retryAt'),0)<=? LIMIT 3`).all(now(ctx),now(ctx))
    await Promise.all(due.map(r=>refreshCalls(ctx,r.wallet)))
  }
  const people = db.prepare('SELECT wallet,name,since FROM community_public').all()
  const followed = new Set(wallet ? db.prepare('SELECT caller FROM community_follow WHERE viewer=?')
    .all(wallet).map(r=>r.caller) : [])
  const byWallet = new Map(people.map(p=>[p.wallet,[]]))
  const feed=[]
  const ours=new Set()
  if(wallet) {
    for(const r of db.prepare('SELECT * FROM calls WHERE wallet=? ORDER BY rowid DESC LIMIT 50').all(wallet)){
      const v=verified(r,ctx)
      if(v)ours.add(v.market)
    }
  }
  const rows=db.prepare(`SELECT c.* FROM calls c JOIN community_public p ON c.wallet=p.wallet
    AND c.rowid>p.after_row AND json_extract(c.record,'$.quotedAt')>=p.since
    ORDER BY c.rowid DESC`)
  for(const row of rows.iterate()){
    const call=verified(row,ctx)
    if(!call)continue
    byWallet.get(call.wallet).push(call)
    if(followed.has(call.wallet))ours.add(call.market)
    feed.push(call)
  }
  const board=people.map(p=>{
    const records=byWallet.get(p.wallet)
    const ranked=records.filter(r=>r.rankEligible)
    return {...p,...profile(records),...reputation(ranked),rankScored:rates(ranked).scored,following:followed.has(p.wallet)}
  }).sort((a,b)=>(b.reputation??-1)-(a.reputation??-1)||b.rankScored-a.rankScored||a.wallet.localeCompare(b.wallet))
  board.forEach((p,i)=>p.rank=p.reputation==null?null:i+1)
  const recommended=board.filter(p=>p.wallet!==wallet&&!p.following&&p.count).map(p=>{
    const sharedMarkets = new Set(byWallet.get(p.wallet).map(r=>r.market).filter(m=>ours.has(m))).size
    return {...p,sharedMarkets}
  }).sort((a,b)=>b.sharedMarkets-a.sharedMarkets).slice(0,8)
  const selected=board.find(p=>p.wallet===q.caller)
  // Membership, private calls, group names and the user's follow list never leave
  // their own scope. Overlap counts are only personalized for the current viewer.
  return {
    mine:board.find(p=>p.wallet===wallet)??null,board,recommended,
    feed:feed.slice(0,50),following:feed.filter(c=>followed.has(c.wallet)).slice(0,50),
    selected:selected?{...selected,calls:byWallet.get(selected.wallet).slice(0,50)}:null
  }
}

function membership({db,wallet,fail},id) {
  const group = typeof id === 'string' && db.prepare(`
    SELECT g.id,g.name,g.owner,m.sharing_since FROM community_groups g
    JOIN community_members m ON m.group_id=g.id WHERE g.id=? AND m.wallet=?
  `).get(id,wallet)
  if (!group) fail(403,'Group unavailable')
  return group
}

function mutate(ctx,action) {
  const {db,body,wallet,fail} = ctx
  if(action==='profile'){
    if(typeof body.enabled!=='boolean') fail(400,'Invalid profile choice')
    if(body.enabled){
      const name=typeof body.name==='string'?body.name.trim():''
      if(!name || name.length>30 || /[\p{C}\p{Zl}\p{Zp}]/u.test(name))fail(400,'Invalid display name')
      db.prepare(`INSERT INTO community_public(wallet,name,since,after_row)
        VALUES(?,?,?,(SELECT coalesce(max(rowid),0) FROM calls))
        ON CONFLICT(wallet) DO UPDATE SET name=excluded.name`).run(wallet,name,now(ctx))
    }else{
      db.prepare('DELETE FROM community_follow WHERE caller=?').run(wallet)
      db.prepare('DELETE FROM community_public WHERE wallet=?').run(wallet)
    }
    return {enabled:body.enabled}
  }
  if(action==='follow'){
    const {caller,enabled}=body
    if(typeof caller!=='string'||typeof enabled!=='boolean'||caller===wallet)fail(400,'Invalid caller')
    if(enabled){
      if(!db.prepare('SELECT 1 FROM community_public WHERE wallet=?').get(caller))fail(404,'Caller unavailable')
      db.prepare('INSERT OR IGNORE INTO community_follow VALUES(?,?)').run(wallet,caller)
    }else db.prepare('DELETE FROM community_follow WHERE viewer=? AND caller=?').run(wallet,caller)
    return {following:enabled}
  }
  if(action==='create') {
    const name = typeof body.name==='string' ? body.name.trim() : ''
    if(!name || name.length>36 || /[\p{C}\p{Zl}\p{Zp}]/u.test(name)) fail(400,'Invalid group name')
    const id = randomBytes(16).toString('hex')
    db.prepare('INSERT INTO community_groups(id,name,owner) VALUES(?,?,?)').run(id,name,wallet)
    db.prepare('INSERT INTO community_members(group_id,wallet) VALUES(?,?)').run(id,wallet)
    return {group:id}
  }
  if(action==='join') {
    const code = hash(String(body.code||'').trim().toLowerCase())
    const group = db.prepare('SELECT id FROM community_groups WHERE invitation=? AND expires>?').get(code,now(ctx))
    if(!group) fail(404,'Invalid or expired invite')
    if(!db.prepare('INSERT OR IGNORE INTO community_members(group_id,wallet) VALUES(?,?)').run(group.id,wallet).changes)
      fail(409,'Already joined')
    db.prepare('UPDATE community_groups SET invitation=NULL,expires=NULL WHERE id=?').run(group.id)
    return {group:group.id}
  }
  const group = membership(ctx,body.group)
  if(action==='invite') {
    if(group.owner!==wallet) fail(403,'Owner only')
    const code=randomBytes(16).toString('hex')
    db.prepare('UPDATE community_groups SET invitation=?,expires=? WHERE id=?').run(hash(code),now(ctx)+24*HOUR,group.id)
    return {group:group.id,code}
  }
  if(action==='sharing') {
    if(typeof body.enabled!=='boolean') fail(400,'Invalid choice')
    if(body.enabled && group.sharing_since==null)
      db.prepare(`UPDATE community_members SET sharing_since=?,after_row=(SELECT coalesce(max(rowid),0) FROM calls)
        WHERE group_id=? AND wallet=?`).run(now(ctx),group.id,wallet)
    if(!body.enabled)
      db.prepare('UPDATE community_members SET sharing_since=NULL,after_row=NULL WHERE group_id=? AND wallet=?').run(group.id,wallet)
    return {group:group.id}
  }
  if(action==='leave') {
    if(group.owner===wallet) {
      db.prepare('DELETE FROM community_members WHERE group_id=?').run(group.id)
      db.prepare('DELETE FROM community_groups WHERE id=?').run(group.id)
    } else db.prepare('DELETE FROM community_members WHERE group_id=? AND wallet=?').run(group.id,wallet)
    return {group:''}
  }
  fail(404,'Unknown action')
}

export async function handle(ctx) {
  const {path,method,db,wallet,fail,q} = ctx
  if(path!=='/community' && !path.startsWith('/community/')) return
  if(path==='/community/public' && method==='GET')return publicView(ctx)
  if(!wallet) fail(401,'Wallet required')
  if(method==='POST'){
    db.exec('BEGIN IMMEDIATE')
    try {
      const result=mutate(ctx,path.slice('/community/'.length))
      db.exec('COMMIT')
      return result
    }catch(e){db.exec('ROLLBACK');throw e}
  }
  if(method!=='GET' || path!=='/community') fail(404,'Unavailable')
  const chosen=q.group
  if(chosen)membership(ctx,chosen)
  const due=chosen ? db.prepare(`
    SELECT DISTINCT c.wallet FROM calls c JOIN community_members m ON c.wallet=m.wallet
    WHERE m.group_id=? AND c.rowid>m.after_row AND c.wallet<>?
      AND json_extract(record,'$.status')<>'resolved' AND json_extract(record,'$.dueAt')<=?
      AND coalesce(json_extract(record,'$.retryAt'),0)<=? LIMIT 3
  `).all(chosen,wallet,now(ctx),now(ctx)) : []
  await Promise.all([wallet,...due.map(r=>r.wallet)].map(w=>refreshCalls(ctx,w)))
  const own=db.prepare('SELECT * FROM calls WHERE wallet=?').all(wallet).map(r=>verified(r,ctx)).filter(Boolean)
  const result={personal:profile(own),groups:db.prepare(`
    SELECT g.id,g.name FROM community_groups g JOIN community_members m ON g.id=m.group_id
    WHERE m.wallet=? ORDER BY g.name`).all(wallet)}
  if(!chosen)return result
  // Recheck access after the asynchronous price refresh.
  const group=membership(ctx,chosen)
  const members=db.prepare('SELECT wallet FROM community_members WHERE group_id=?').all(chosen)
  const records=db.prepare(`
    SELECT c.* FROM calls c JOIN community_members m ON c.wallet=m.wallet
    WHERE m.group_id=? AND c.rowid>m.after_row AND json_extract(c.record,'$.quotedAt')>=m.sharing_since
    ORDER BY c.rowid DESC
  `).all(chosen).map(row=>verified(row,ctx)).filter(Boolean)
  result.group={id:chosen,name:group.name,owner:group.owner===wallet,sharing:group.sharing_since!=null,
    members:members.map(m=>({wallet:m.wallet,...profile(records.filter(r=>r.wallet===m.wallet))})),
    calls:records.slice(0,50)}
  return result
}
