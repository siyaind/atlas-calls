import {readFileSync} from 'node:fs'

// The Android DAL verifier compares the literal media type. Vercel's static
// JSON handler appends a charset, so return the signed app association as bytes.
const links=readFileSync(new URL('../lib/association.json',import.meta.url))
export default function association(req,res){
  res.setHeader('Content-Type','application/json')
  res.setHeader('Cache-Control','public, max-age=300, s-maxage=86400')
  res.end(links)
}
