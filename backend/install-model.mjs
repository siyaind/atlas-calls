import {mkdir,writeFile} from 'node:fs/promises'
import {createHash} from 'node:crypto'
import {fileURLToPath} from 'node:url'
import {join} from 'node:path'
const dir=fileURLToPath(new URL('./local/minilm',import.meta.url))
const root='https://huggingface.co/Xenova/all-MiniLM-L6-v2/resolve/751bff37182d3f1213fa05d7196b954e230abad9/'
await mkdir(dir,{recursive:true})
for(const [path,name,expected] of [
 ['vocab.txt','vocab.txt','fb140275c155a9c7c5a3b3e0e77a9e839594a938'],
 ['onnx/model_quantized.onnx','weights.onnx','afdb6f1a0e45b715d0bb9b11772f032c399babd23bfc31fed1c170afc848bdb1']
]){
 const result=await fetch(root+path,{signal:AbortSignal.timeout(100000)})
 if(!result.ok)throw Error('Download failed '+result.status)
 const bytes=Buffer.from(await result.arrayBuffer())
 const digest=expected.length===40?createHash('sha1').update('blob '+bytes.length+'\0'):createHash('sha256')
 if(digest.update(bytes).digest('hex')!==expected)throw Error('Model checksum mismatch')
 await writeFile(join(dir,name),bytes)
 console.log('Verified',name)
}
