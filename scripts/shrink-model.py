"""Shrinks the streaming encoder of a sherpa-onnx model from 8 to 4 bits: shrink-model.py encoder.onnx out.onnx 32"""
import onnx,sys,collections,numpy as np
from onnx import numpy_helper as nh, helper as oh
src,dst,bs=sys.argv[1],sys.argv[2],int(sys.argv[3])
m=onnx.load(src); g=m.graph
init={t.name:t for t in g.initializer}
prod={o:n for n in g.node for o in n.output}
cons=collections.defaultdict(list)
for n in g.node:
    for i in n.input: cons[i].append(n)
c=collections.Counter(); drop=set(); new={}; skipped=0
def val(name):
    if name in init: return nh.to_array(init[name])
    p=prod.get(name)
    if p is not None and p.op_type=='Constant': return nh.to_array(p.attribute[0].t)
for n in g.node:
    if n.op_type in('MatMulInteger','ConvInteger'):
        w=val(n.input[1]); c[n.op_type+('' if w is not None else ' dyn')]+=0 if w is None else w.nbytes
    if n.op_type!='MatMulInteger': continue
    w=val(n.input[1])
    if w is None or w.ndim!=2 or w.shape[0]<bs: skipped+=1; continue
    dql=prod[n.input[0]]
    cast=cons[n.output[0]]; assert len(cast)==1 and cast[0].op_type=='Cast'
    mul=cons[cast[0].output[0]]; assert len(mul)==1 and mul[0].op_type=='Mul'
    sc=[i for i in mul[0].input if i!=cast[0].output[0]][0]; sp=prod[sc]; assert sp.op_type=='Mul'
    ws=[val(i) for i in sp.input if val(i) is not None]; assert len(ws)==1,(n.name,len(ws))
    zp=val(n.input[3]) if len(n.input)>3 and n.input[3] else 0
    W=(w.astype(np.float32)-np.asarray(zp,np.float32))*ws[0].astype(np.float32)   # K x N
    K,N=W.shape; nb=-(-K//bs); P=np.zeros((N,nb*bs),np.float32); P[:,:K]=W.T; P=P.reshape(N,nb,bs)
    # symmetric 4 bits, the scale that loses least among a few
    ext=np.take_along_axis(P,np.abs(P).argmax(-1)[...,None],-1)
    best=None
    for k in (1.,.95,.9,.85,.8):
        s=ext*k/-8; s1=np.where(s==0,1,s); q=np.clip(np.round(P/s1)+8,0,15); e=(((q-8)*s1-P)**2).sum(-1,keepdims=True)
        if best is None: best=[e,q,s1]
        else:
            b=e<best[0]; best=[np.where(b,e,best[0]),np.where(b,q,best[1]),np.where(b,s1,best[2])]
    q=best[1].astype(np.uint8); blob=(q[...,0::2]|(q[...,1::2]<<4)).astype(np.uint8)
    base=n.name.replace('/','_')
    g.initializer.append(nh.from_array(blob,base+'_b4')); g.initializer.append(nh.from_array(best[2].reshape(-1).astype(np.float32),base+'_s4'))
    new[id(mul[0])]=oh.make_node('MatMulNBits',[dql.input[0],base+'_b4',base+'_s4'],[mul[0].output[0]],name=base+'_nb',domain='com.microsoft',K=K,N=N,bits=4,block_size=bs,accuracy_level=4)
    drop|={id(n),id(cast[0])}
    c['replaced']+=1
nodes=[]
for n in g.node:
    if id(n) in new: nodes.append(new[id(n)])
    elif id(n) not in drop: nodes.append(n)
# prune what nobody reads any more
outs={o.name for o in g.output}
while True:
    used=set(outs)|{i for n in nodes for i in n.input}
    for n in nodes:
        for a in n.attribute:
            if a.HasField('g'):
                for k in a.g.node: used|=set(k.input)
                used|={o.name for o in a.g.output}
    keep=[n for n in nodes if any(o in used for o in n.output)]
    if len(keep)==len(nodes): break
    nodes=keep
del g.node[:]; g.node.extend(nodes)
ini=[t for t in g.initializer if t.name in used]; del g.initializer[:]; g.initializer.extend(ini)
if not any(o.domain=='com.microsoft' for o in m.opset_import): m.opset_import.append(oh.make_opsetid('com.microsoft',1))
onnx.save(m,dst); print(dict(c),'skipped',skipped)
