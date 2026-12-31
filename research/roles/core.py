"""Frozen P32 controlled comparison primitives. No target execution."""
from collections import Counter, defaultdict
from hashlib import sha256
from itertools import permutations, combinations
import json
import math
from pathlib import Path
import re

HOME = Path(__file__).resolve().parent
DATA = HOME.parents[1]/'fixtures/role-study'
TRAIN = ('TrainA','TrainB')
DEV = ('DevA','DevB')
EVAL = ('EvalA','EvalB')
FEATURES = 'name field type ast behavior context comment doc'.split()
FRONTS = ('source','bytecode')


def read(path):
    return json.loads(path.read_bytes())


def write(path, value):
    path.parent.mkdir(exist_ok=True,parents=True)
    with path.open('xb') as f:
        f.write((json.dumps(value,sort_keys=True,ensure_ascii=False,allow_nan=False,
                            separators=(',',':'))+'\n').encode())


def checksum(path):
    return sha256(path.read_bytes()).hexdigest()


def verify(path, expected):
    if not path.is_file() or path.is_symlink() or checksum(path)!=expected:
        raise ValueError('input drift '+str(path))


def validate_split(facts, names):
    if set(facts)!=set(names) or len(set(names))!=len(names):
        raise ValueError('family split')
    trees = {}
    for name,f in facts.items():
        if not f['tree'] or f['tree'] in trees:
            raise ValueError('tree overlap '+name+' '+str(trees.get(f['tree'])))
        trees[f['tree']] = name
        if set(f['source'])!=set(f['bytecode']):
            raise ValueError('frontend mismatch '+name)


def terms(text):
    return Counter(re.findall(r'[a-z0-9_]+|[+*/=-]',text.lower()))


def cosine(a,b):
    norm = math.sqrt(sum(x*x for x in a.values())*sum(x*x for x in b.values()))
    return sum(x*b.get(k,0) for k,x in a.items())/norm if norm else 0.


def signature(family,name):
    return f'{family}.{name}()V'


def model(train):
    validate_split(train,TRAIN)
    anchors = {}
    for front in FRONTS:
        anchors[front] = [[f['behavior']=='increase',f] for t in train.values()
                          for f in t[front].values() if f['behavior'] in ('increase','decrease')]
        if Counter(y for y,_ in anchors[front])!={True:2,False:2}:
            raise ValueError('direction anchors')
    frequencies = Counter()
    for family,f in train.items():
        for site in f['sites'].values():
            for name in site['calls']:
                frequencies[signature(family,name)] += 1
    return dict(anchors=anchors,frequencies=dict(frequencies),train=sorted(train))


def predict(features, anchors, channels):
    def evidence(k):
        query = terms(features[k])
        return math.fsum((1 if y else -1)*cosine(query,terms(ref[k])) for y,ref in anchors)/2
    margin = math.fsum(evidence(k) for k in channels)
    return (margin>0 if abs(margin)>1e-10 else None,abs(margin)/max(1,len(channels)))


def schemes(anchors):
    channels = [k for k in FEATURES if all(k in f for _,f in anchors)]
    arms = {'empty':[],'full':channels,'no_verify':channels}
    for k in channels:
        arms['only_'+k] = [k]
        arms['without_'+k] = [v for v in channels if v!=k]
    return arms


def units(family,facts,front,arm,roles,frequencies,verify_paths=True):
    def row(layer,key,first,pred,confidence,detail=None):
        sig = signature(family,first)
        n = frequencies.get(sig,0)
        return dict(family=family,front=front,arm=arm,layer=layer,id=key,
                    signature=sig,bucket='0' if n==0 else '1-5' if n<=5 else '6-20' if n<=20 else '21+',
                    variant=variant[first],pred=pred,confidence=round(confidence,12),
                    reason='direction_tie' if pred is None else None,detail=detail)
    variant = read(HOME/'variants.json')['names']
    for key,(pred,c) in sorted(roles.items()):
        yield row('role',key,key,pred,c)
    for layer,pairs in [('rule',permutations(sorted(roles),2)),('pair',combinations(sorted(roles),2))]:
        for a,b in pairs:
            x,c = roles[a]
            y,d = roles[b]
            pred = None if None in (x,y) else (x and not y if layer=='rule' else x==y)
            yield row(layer,a+'/'+b,a,pred,min(c,d))
    for key,site in sorted(facts['sites'].items()):
        names = site['calls']
        first = site['first']
        if not names or first!=names[0] or site['path'] not in ('same','missing','other','conditional','both'):
            raise ValueError('unsupported template '+family+key)
        signs = [roles[k][0] for k in names]
        if None in signs:
            pred = None
        elif not signs[0]:
            pred = False
        elif verify_paths:
            pred = site['path'] not in ('same','both') or any(signs[1:])
        else:
            pred = signs[1:].count(False)!=1
        yield row('site',key,first,pred,min(roles[n][1] for n in names),site)


def infer(m, facts):
    unavailable = {}
    for front in FRONTS:
        anchors = m['anchors'][front]
        arms = schemes(anchors)
        unavailable[front] = {k:'not emitted by frontend' for k in FEATURES if k not in arms['full']}
        for family,f in sorted(facts.items()):
            for arm,channels in arms.items():
                roles = {k:predict(v,anchors,channels) for k,v in f[front].items()}
                yield from units(family,f,front,arm,roles,m['frequencies'],arm!='no_verify')


def truth(row,gold):
    g = gold[row['family']]
    if row['layer'] in ('role','site'):
        return g[row['id']]
    a,b = [g[n] for n in row['id'].split('/')]
    return None if None in (a,b) else (a==b if row['layer']=='pair' else a and not b)


def ratio(a,b):
    return a/b if b else None


def metrics(rows):
    known = [(y,p) for y,p in rows if y is not None]
    decided = [(y,p) for y,p in known if p is not None]
    c = Counter(known)
    tp,fp = c[True,True],c[False,True]
    tn,fn = c[False,False]+c[False,None],c[True,False]+c[True,None]
    correct = tp+c[False,False]
    return dict(total=len(rows),unknown=len(rows)-len(known),decided=len(decided),
                correct=correct,wrong=len(decided)-correct,accuracy=ratio(correct,len(known)),
                coverage=ratio(len(decided),len(known)),tp=tp,fp=fp,tn=tn,fn=fn,
                precision=ratio(tp,tp+fp),recall=ratio(tp,tp+fn),f1=ratio(2*tp,2*tp+fp+fn),
                skipPositive=c[True,None],skipNegative=c[False,None])


def aggregate(rows,gold,by):
    groups = defaultdict(list)
    for r in rows:
        groups[':'.join(r[k] for k in by)].append((truth(r,gold),r['pred']))
    return {k:metrics(v) for k,v in groups.items()}


def compare(rows,gold):
    groups = aggregate(rows,gold,['front','arm','layer'])
    deltas = {}
    for key,v in groups.items():
        front,arm,layer = key.split(':')
        if arm.startswith('only_'):
            def acc(a):
                return groups[f'{front}:{a}:{layer}']['accuracy']
            feature = arm[5:]
            deltas[f'{front}:{feature}:{layer}'] = dict(add=v['accuracy']-acc('empty'),
                remove=acc('without_'+feature)-acc('full'))
    return dict(groups=groups,deltas=deltas,
                families=aggregate(rows,gold,['front','arm','layer','family']),
                variants=aggregate([r for r in rows if r['layer']=='role'],gold,['front','arm','variant']))
