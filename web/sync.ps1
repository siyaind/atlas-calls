$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
  New-Item -ItemType Directory -Path lib -Force | Out-Null
  Copy-Item -LiteralPath public/.well-known/assetlinks.json -Destination lib/association.json
  $model='../backend/local/minilm'
  if(Test-Path "$model/weights.onnx"){
    if((Get-FileHash "$model/weights.onnx").Hash -ne 'afdb6f1a0e45b715d0bb9b11772f032c399babd23bfc31fed1c170afc848bdb1'){throw 'Model verification failed'}
    New-Item -ItemType Directory -Path lib/local/minilm -Force |Out-Null
    foreach($name in @('weights.onnx','vocab.txt')){Copy-Item -LiteralPath "$model/$name" -Destination "lib/local/minilm/$name"}
  }
  Get-ChildItem ../backend -File -Filter '*.mjs' | Where-Object { $_.Name -notmatch 'test\.mjs|server\.mjs|live-check\.mjs|install-model\.mjs' } | Copy-Item -Destination lib
  $orca=(Get-Content lib/orca.mjs -Raw).TrimEnd()
  Set-Content lib/orca.mjs ($orca.Replace('./swap-lib/package.json','../package.json')) -Encoding utf8
  $source=(Get-Content lib/swap.mjs -Raw).TrimEnd()
  $source=$source.Replace('./swap-lib/package.json','../package.json')
  $source=$source.Replace('  const p = pending.get(body.token)',@'
  let p = pending.get(body.token)
  if(ctx.checkpoint){
    const row=ctx.db.prepare('SELECT data FROM proposals WHERE id=? AND expires>?').get(String(body.token),Date.now())
    p=row?JSON.parse(row.data):undefined
    if(p?.tx)p.tx=VersionedTransaction.deserialize(Buffer.from(p.tx,'base64'))
  }
'@)
  $source=$source.Replace('  pending.delete(body.token)',@'
  pending.delete(body.token)
  if(ctx.checkpoint){
    ctx.db.prepare('DELETE FROM proposals WHERE id=?').run(body.token)
    await ctx.checkpoint()
    if(p.expires<=Date.now())fail(409,'Quote expired')
  }
'@)
  $source=$source.Replace('routes, edge, tradeoff, slippageBps})',@'
routes, edge, tradeoff, slippageBps})
  if(ctx.checkpoint){
    const proposal=pending.get(token)
    db.prepare('DELETE FROM proposals WHERE expires<=?').run(Date.now())
    db.prepare('INSERT INTO proposals VALUES(?,?,?)').run(token,expires,JSON.stringify({...proposal,tx:proposal.tx ? Buffer.from(proposal.tx.serialize()).toString('base64'):null}))
    pending.delete(token)
  }
'@)
  if(($source.Split('ctx.checkpoint').Count -lt 5)){throw 'Proposal adapter failed'}
  Set-Content lib/swap.mjs $source -Encoding utf8
}finally{Pop-Location}
