import {createPublicKey, randomBytes, verify} from 'node:crypto'

const HOUR = 3_600_000
const CHALLENGE_TTL = 120_000
const SOL = {type: 'coin', id: 'solana', symbol: 'SOL', name: 'Solana', network: '', address: ''}
const WRAPPED_SOL = 'So11111111111111111111111111111111111111112'
const now = ctx => ctx.now?.() ?? Date.now()

export function init(db) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS calls (
      id TEXT PRIMARY KEY, wallet TEXT NOT NULL, record TEXT NOT NULL
    );
    CREATE INDEX IF NOT EXISTS calls_by_wallet ON calls(wallet);
    CREATE TABLE IF NOT EXISTS calls_challenges (
      id TEXT PRIMARY KEY, purpose TEXT NOT NULL, wallet TEXT NOT NULL,
      device TEXT NOT NULL, expires INTEGER NOT NULL, message TEXT NOT NULL, draft TEXT
    );
  `)
}

// Parse the complete public key, including leading zero bytes. Reject small-order
// keys that can otherwise admit a signature without proving wallet ownership.
export function walletKey(address, fail) {
  const invalid = () => fail(400, 'Invalid Solana wallet address.')
  if (typeof address !== 'string' || address.length < 32 || address.length > 44) invalid()
  let value = 0n
  for (const c of address) {
    const digit = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'.indexOf(c)
    if (digit < 0) invalid()
    value = value * 58n + BigInt(digit)
  }
  const bytes = Buffer.alloc(32)
  let pos = 32
  while (value && pos > 0) {
    bytes[--pos] = Number(value & 255n)
    value >>= 8n
  }
  if (value || pos !== address.match(/^1*/)[0].length) invalid()
  const y = BigInt('0x' + Buffer.from(bytes).reverse().toString('hex')) & ((1n << 255n) - 1n)
  if (y < 2n || y >= (1n << 255n) - 20n ||
      y === 325606250916557431795983626356110631294008115727848805560023387167927233504n ||
      y === 39382357235489614581723060781553021112529911719440698176882885853963445705823n) invalid()
  return createPublicKey({key: Buffer.concat([Buffer.from('302a300506032b6570032100', 'hex'), bytes]), type:'spki', format:'der'})
}

function issue(ctx, purpose, wallet, draft) {
  const {db,device} = ctx
  const id = randomBytes(24).toString('hex')
  const expires = now(ctx) + CHALLENGE_TTL
  const message = [
    purpose === 'login' ? 'Atlas Calls • Sign in on this device' : 'Atlas Calls • Paper decision',
    'No funds move. No spending access.',
    'Wallet ' + wallet,
    ...(draft ? [
      'Decision ' + draft.decision.toUpperCase() + ' • ' + draft.asset.symbol,
      'Market ' + marketId(draft.asset),
      ...(draft.asset.pool ? ['Pool ' + draft.asset.pool] : []),
      'Reference USD ' + draft.entryUsd + ' vs ' + draft.benchmark + ' USD ' + draft.entrySolUsd,
      'Duration 1 hour from acceptance. Compare percentage returns.',
      'Quote ' + new Date(draft.quotedAt).toISOString()
    ] : []),
    'Nonce ' + id, 'Expires ' + new Date(expires).toISOString()
  ].join('\n')
  db.prepare('DELETE FROM calls_challenges WHERE expires <= ?').run(now(ctx))
  db.prepare('INSERT INTO calls_challenges VALUES(?,?,?,?,?,?,?)')
    .run(id,purpose,wallet,device,expires,message,JSON.stringify(draft ?? null))
  return {id, message, expires, draft}
}

function accept(ctx, purpose) {
  const {db,body,fail,device,wallet} = ctx
  const {id,signature} = body
  if (typeof id !== 'string' || typeof signature !== 'string' || !/^[a-zA-Z0-9+/]{86}==$/.test(signature)) {
    fail(400, 'A valid signed challenge is required.')
  }
  const row = db.prepare('SELECT * FROM calls_challenges WHERE id=? AND device=? AND purpose=?').get(id,device,purpose)
  if (!row || row.expires <= now(ctx) || (purpose === 'call' && row.wallet !== wallet)) {
    fail(409,'Challenge expired or already used. Please retry.')
  }
  if (!verify(null,Buffer.from(row.message),walletKey(row.wallet,fail),Buffer.from(signature,'base64'))) {
    fail(401,'Signature did not match this wallet and request.')
  }
  if (!db.prepare('DELETE FROM calls_challenges WHERE id=?').run(id).changes) fail(409,'Already used.')
  return row
}

function marketId(a) {
  return a.type === 'token' ? a.network + '/' + a.address : a.type + '/' + a.id
}

function readAsset({body,fail}) {
  const raw = body.asset || {}
  const clean = (v,limit) => typeof v === 'string'
    ? v.replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]/gu,'').trim().slice(0,limit) : ''
  const asset = {
    type:raw.type, id:clean(raw.id,150), network:clean(raw.network,50),
    address:clean(raw.address,180), name:clean(raw.name,120), symbol:clean(raw.symbol,40)
  }
  const valid = s => /^[A-Za-z0-9_][A-Za-z0-9_.:-]*$/.test(s)
  if (!asset.symbol || !(asset.type === 'token' ? valid(asset.network) && valid(asset.address) :
      ['coin','rwa'].includes(asset.type) && valid(asset.id))) fail(400,'Select a supported asset first.')
  return asset
}

function singleDollar(asset) {
  return (asset.type === 'coin' && asset.id === SOL.id) ||
    (asset.type === 'token' && asset.network === 'solana' && asset.address === WRAPPED_SOL)
}

async function snapshot(ctx, asset, at) {
  const isSol = singleDollar(asset)
  const [token,base] = await Promise.all([
    ctx.price(asset,asset.pool ? at ?? now(ctx) : at),
    isSol ? {usd:1,at:at ?? now(ctx)} : ctx.price(SOL,at)
  ])
  // A missing or stale market must never be scored as a loss or flat return.
  const target = at ?? now(ctx)
  for (const point of [token,base]) {
    if (!point || !Number.isFinite(point.usd) || point.usd <= 0 ||
        !Number.isFinite(point.at) || Math.abs(point.at-target) > 600_000) {
      ctx.fail(422,'No reliable price within ten minutes of the requested time.')
    }
  }
  return {usd:token.usd, benchmarkUsd:base.usd, at:token.at, benchmarkAt:base.at}
}

async function preview(ctx, at) {
  const asset = readAsset(ctx)
  const decision = ctx.body.decision
  if (!['follow','pass'].includes(decision)) ctx.fail(400, 'Choose Follow or Pass.')
  if (asset.type === 'token') {
    // Select the market server-side. Keep one pool from entry to review, even
    // if the token migrates or another pool takes the lead during the hour.
    const pools = await ctx.cg('/onchain/networks/' + asset.network + '/tokens/' +
      asset.address + '/pools',{},90)
    asset.pool = pools?.data?.[0]?.attributes?.address
    if (!asset.pool) ctx.fail(422,'No pool available for this token.')
  }
  const snap = await snapshot(ctx,asset,at)
  return {
    asset,decision,benchmark:singleDollar(asset) ? 'USD' : 'SOL',
    quotedAt:at ?? now(ctx), entryUsd:snap.usd,entrySolUsd:snap.benchmarkUsd,
    entryAt:snap.at,entryBenchmarkAt:snap.benchmarkAt
  }
}

function score(record, snap) {
  const returnPct = (snap.usd / record.entryUsd - 1) * 100
  const solReturnPct = (snap.benchmarkUsd / record.entrySolUsd - 1) * 100
  const edgePct = returnPct - solReturnPct
  const correct = Math.abs(edgePct) < 1e-9 ? null : record.decision === 'follow' ? edgePct > 0 : edgePct < 0
  return {
    ...record,status:'resolved',exitUsd:snap.usd,exitSolUsd:snap.benchmarkUsd,
    exitAt:snap.at,exitBenchmarkAt:snap.benchmarkAt,returnPct,solReturnPct,edgePct,correct
  }
}

export async function refreshCalls(ctx, wallet) {
  if (!wallet) return []
  const calls = ctx.db.prepare('SELECT record FROM calls WHERE wallet=? ORDER BY rowid DESC')
    .all(wallet).map(row => JSON.parse(row.record))
  const due = calls.filter(r => r.status !== 'resolved' && r.dueAt <= now(ctx) && (r.retryAt ?? 0) <= now(ctx))
  // Bound upstream calls per visit. Recover older or unpriced observations on later refreshes.
  await Promise.all(due.slice(0,5).map(async record => {
    const previous = JSON.stringify(record)
    let updated
    try {
      updated = score(record,await snapshot(ctx,record.asset,record.dueAt))
      delete updated.retryAt
    } catch {
      updated = {...record,status:'unavailable',retryAt:now(ctx)+60_000}
    }
    ctx.db.prepare('UPDATE calls SET record=? WHERE id=? AND record=?').run(JSON.stringify(updated),record.id,previous)
    Object.assign(record,updated)
  }))
  return calls
}

export async function handle(ctx) {
  const {body,wallet,method,path,db,fail} = ctx
  if (method === 'POST' && path === '/auth/challenge') {
    walletKey(body.wallet, fail)
    return issue(ctx,'login',body.wallet)
  }
  if (method === 'POST' && path === '/auth/verify') {
    const row = accept(ctx,'login')
    return {wallet:row.wallet,token:ctx.createSession(row.wallet)}
  }
  if (method === 'POST' && path === '/calls/replay') {
    // Replay uses only past observations and never writes a call or reputation.
    const dueAt = Math.floor((now(ctx)-900_000)/60_000)*60_000
    const createdAt = dueAt-HOUR
    const draft = await preview(ctx,createdAt)
    return {call:score({...draft,dueAt,createdAt,replay:true},await snapshot(ctx,draft.asset,dueAt))}
  }
  if (!['/calls','/calls/challenge'].includes(path)) return
  if (!wallet) fail(401,'Connect a wallet first.')
  if (method === 'GET' && path === '/calls') return {calls:await refreshCalls(ctx,wallet)}
  if (method === 'POST' && path === '/calls/challenge') return issue(ctx,'call',wallet,await preview(ctx))
  if (method === 'POST' && path === '/calls') {
    const row = accept(ctx,'call')
    const draft = JSON.parse(row.draft)
    const createdAt = now(ctx)
    const open = db.prepare("SELECT record FROM calls WHERE wallet=? AND json_extract(record,'$.dueAt')>?").all(wallet,createdAt)
    if (open.some(r => marketId(JSON.parse(r.record).asset) === marketId(draft.asset))) {
      fail(409,'You already have an active call on this asset.')
    }
    const call = {
      ...draft,id:row.id,wallet,createdAt,dueAt:createdAt+HOUR,status:'pending',
      message:row.message,signature:body.signature,exitUsd:null,exitSolUsd:null,returnPct:null,
      solReturnPct:null,edgePct:null,correct:null
    }
    db.prepare('INSERT INTO calls VALUES(?,?,?)').run(call.id,wallet,JSON.stringify(call))
    return {call}
  }
}
