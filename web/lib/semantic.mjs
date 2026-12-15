import {existsSync,readFileSync} from 'node:fs'
import {createHash} from 'node:crypto'

const weights=new URL('./local/minilm/weights.onnx',import.meta.url)
const vocabFile=new URL('./local/minilm/vocab.txt',import.meta.url)
let ready
async function initialize(){
 const bytes=readFileSync(weights)
 if(createHash('sha256').update(bytes).digest('hex')!=='afdb6f1a0e45b715d0bb9b11772f032c399babd23bfc31fed1c170afc848bdb1')throw Error('Invalid model')
 const vocab=new Map(readFileSync(vocabFile,'utf8').split(/\r?\n/).map((word,i)=>[word,i]))
 const ort=await import('onnxruntime-web/wasm')
 ort.env.wasm.numThreads=1
 const model=await ort.InferenceSession.create(bytes,{executionProviders:['wasm']})
 return {ort,model,vocab}
}
function tokenize(text,vocab){
 const words=text.toLowerCase().normalize('NFD').replace(/\p{M}/gu,'').match(/[\p{L}\p{N}]+|[^\s]/gu)||[]
 const ids=[101]
 for(const word of words){
   const pieces=[]
   let pos=0
   while(pos<word.length && word.length<=100){
     let end=word.length,token
     while(pos<end){
       token=vocab.get((pos?'##':'')+word.slice(pos,end))
       if(token!=null)break
       end--
     }
     if(token==null)break
     pieces.push(token)
     pos=end
   }
   ids.push(...(pos===word.length?pieces:[100]))
   if(ids.length>=95)break
 }
 return [...ids.slice(0,95),102]
}
async function embeddings(strings){
 const {ort,model,vocab}=await (ready??=initialize())
 const rows=strings.map(s=>tokenize(s,vocab))
 const shape=[rows.length,Math.max(...rows.map(a=>a.length))]
 const total=shape[0]*shape[1],ids=new BigInt64Array(total),mask=new BigInt64Array(total)
 rows.forEach((row,i)=>row.forEach((token,j)=>{ids[i*shape[1]+j]=BigInt(token);mask[i*shape[1]+j]=1n}))
 const make=arr=>new ort.Tensor('int64',arr,shape)
 const inputs={input_ids:make(ids),attention_mask:make(mask)}
 if(model.inputNames.includes('token_type_ids'))inputs.token_type_ids=make(new BigInt64Array(total))
 const output=await model.run(inputs)
 const hidden=output.last_hidden_state||output[model.outputNames[0]]
 const width=hidden.dims[2]
 return rows.map((row,i)=>{
    const v=new Float32Array(width)
    for(let j=0;j<row.length;j++){
      const start=(i*shape[1]+j)*width
      for(let k=0;k<width;k++)v[k]+=hidden.data[start+k]
    }
    const norm=Math.hypot(...v)||1
    return v.map(x=>x/norm)
 })
}
const dot=(a,b)=>a.reduce((s,x,i)=>s+x*b[i],0)
export async function semantic(question,lines,limit=3){
 if(!existsSync(weights)||!existsSync(vocabFile)||!lines.length)return null
 const candidates=[...new Set(lines)].slice(0,22)
 const vectors=[]
 const strings=[question||candidates.slice(0,4).join(' '),...candidates]
 for(let i=0;i<strings.length;i+=6)vectors.push(...await embeddings(strings.slice(i,i+6)))
 const [query,...others]=vectors
 const order=others.map((v,i)=>({i,score:dot(query,v)})).sort((a,b)=>b.score-a.score)
 if(question&&order[0].score<.16)return null
 const chosen=[]
 for(const x of order){
    if(chosen.some(i=>dot(others[i],others[x.i])>.86))continue
    if(question&&x.score<order[0].score*.62)continue
    chosen.push(x.i)
    if(chosen.length>=limit)break
 }
 return chosen.sort((a,b)=>a-b).map(i=>candidates[i]).join(' ')
}
