"""P31 supplementary report v1. Run seal and replay as separate processes."""
import json
import platform
from pathlib import Path
from collections import defaultdict, Counter
from p30 import digest, encode, read_member
from p31_stats import supplement

FILES = ('units','predictions','training','config','model','reference','labels')
HERE = Path(__file__).resolve().parent
DEFAULT = HERE/'replay-v1'


def index(rows,name):
    result = {}
    for row in rows:
        key = row['id']
        if key in result:
            raise ValueError(f'{name}: duplicate {key}')
        result[key] = row
    return result


def validate(data,legacy):
    units = index(data['units'],'units')
    preds = index(data['predictions'],'predictions')
    if not units:
        raise ValueError('empty units')
    if legacy:
        # Only the registered historical count fixture can invoke this adapter.
        if (digest(encode(data['units'])),digest(encode(data['predictions']))) != LEGACY:
            raise ValueError('legacy units/predictions mismatch')
        u = units['wrapped']
        if u['group']!='P9-NO_SUMMARY' or u['variant']!='wrapped' or 'wrapped' in preds:
            raise ValueError('unexpected legacy exception')
        preds['wrapped'] = dict(id='wrapped',pred=None,reason='no_summary')
    if units.keys()!=preds.keys():
        raise ValueError('predictions membership '+str(units.keys() ^ preds.keys()))
    for key,row in preds.items():
        if type(row['pred']) not in (bool,type(None)) or (row['pred'] is None and not row['reason']):
            raise ValueError('prediction or reason '+key)
    return units,preds


def seal(folder, label_hash, legacy=False):
    files = {k:read_member(folder,k+'.json') for k in FILES if k!='labels'}
    data = {k:json.loads(v) for k,v in files.items()}
    units,_ = validate(data,legacy)
    if legacy and label_hash != 'e55920e1d654ea1b483f330cb9f7c538a5585624fec3e8fc9696562215e6e3df':
        raise ValueError('legacy label digest')
    receipt = dict(version=1, legacy=legacy, count=len(units), rows=len(data['predictions']),
                   environment=dict(platform=platform.platform(),python=platform.python_version()),
                   hashes={**{k:digest(v) for k,v in files.items()},'labels':label_hash},
                   registration=digest((HERE.parent/'docs/p29.md').read_bytes()),
                   implementation={n:digest((HERE/n).read_bytes()) for n in
                                   ('p30.py','p31.py','p31_stats.py')})
    raw = encode(receipt)
    with (folder/'seal.json').open('xb') as out:
        out.write(raw)
    return digest(raw)


def ratio(a,b):
    return a/b if b else None


def matrix(tp,fp,tn,fn):
    n = tp+fp+tn+fn
    return dict(tp=tp,fp=fp,tn=tn,fn=fn,n=n,accuracy=ratio(tp+tn,n),
                precision=ratio(tp,tp+fp),recall=ratio(tp,tp+fn),f1=ratio(2*tp,2*tp+fp+fn))


def metrics(rows):
    c = Counter((y,p) for y,p,_ in rows)
    tp,fp,tn,fn = c[True,True],c[False,True],c[False,False],c[True,False]
    pos,neg = c[True,None],c[False,None]
    d = matrix(tp,fp,tn,fn)
    overall = matrix(tp,fp,tn+neg,fn+pos)
    return dict(decided=d,overall=overall,skipPositive=pos,skipNegative=neg,
                unknown=len(rows)-overall['n'],coverage=ratio(d['n'],overall['n']),
                abstention=ratio(pos+neg,overall['n']),
                reasons=dict(Counter(r for _,p,r in rows if p is None)))


def frequencies(training):
    sites = {s:set() for s in training['signatures']}
    for s,site,rule_family,_ in training['witnesses']:
        sites[s].add((site,rule_family))
    counts = {s:len(v) for s,v in sites.items()}
    buckets = {s:'0' if n==0 else '1-5' if n<=5 else '6-20' if n<=20 else '21+'
               for s,n in counts.items()}
    support = defaultdict(set)
    for method,rule in training['support']:
        support[rule].add(method)
    return dict(counts=counts,buckets=buckets,support={k:len(v) for k,v in support.items()},
                methods=len(set().union(*support.values())))


def replay(folder, expected):
    raw = read_member(folder,'seal.json')
    if digest(raw)!=expected:
        raise ValueError('seal digest')
    receipt = json.loads(raw)
    if receipt['version']!=1:
        raise ValueError('seal version')
    if digest((HERE.parent/'docs/p29.md').read_bytes())!=receipt['registration']:
        raise ValueError('registration')
    for name,h in receipt['implementation'].items():
        if digest(read_member(HERE,name))!=h:
            raise ValueError('implementation '+name)
    data = {}
    for name in FILES:
        raw = read_member(folder,name+'.json')
        if digest(raw)!=receipt['hashes'][name]:
            raise ValueError(name+' digest')
        data[name] = json.loads(raw)
    units,preds = validate(data,receipt['legacy'])
    if len(units)!=receipt['count'] or len(data['predictions'])!=receipt['rows']:
        raise ValueError('unit/row count')
    gold = index(data['labels'],'labels')
    if gold.keys()!=units.keys():
        raise ValueError('labels membership '+str(gold.keys() ^ units.keys()))
    groups = defaultdict(list)
    families = defaultdict(lambda:defaultdict(list))
    layers = {}
    for key,u in units.items():
        if not u['include']:
            continue
        group = u['group']
        if layers.setdefault(group,u['layer'])!=u['layer']:
            raise ValueError('mixed units '+group)
        y = gold[key]['truth']
        if type(y) not in (bool,type(None)):
            raise ValueError('truth '+key)
        row = y,preds[key]['pred'],preds[key]['reason']
        groups[group].append(row)
        families[group][u['family']].append(row)
    return dict(version='supplement-v1',seal=expected,config=data['config'],layers=layers,
                groups={g:metrics(v) for g,v in groups.items()},
                families={g:{f:metrics(rows) for f,rows in fs.items()} for g,fs in families.items()},
                uncertainty='one illustrative family per group, no population interval',
                training=frequencies(data['training']),supplement=supplement(data['reference']))


LEGACY = ('69814edb94bb613bc0b19edb8685747985f3a6dea496cbe2fcc7a913675ed4ae','f7e3dbaa7945c805c3a8b7106084f09df41e1db2160c50b20d4ffea8037f7979')

if __name__=='__main__':
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument('action',choices=['seal','replay','check'])
    parser.add_argument('sha256')
    parser.add_argument('--folder',type=Path,default=DEFAULT)
    parser.add_argument('--historical-example',action='store_true')
    args = parser.parse_args()
    if args.action=='seal':
        print(seal(args.folder,args.sha256,args.historical_example))
    else:
        output = encode(replay(args.folder,args.sha256))
        if args.action=='check':
            if output!=read_member(args.folder,'result.json'):
                raise ValueError('result.json differs')
            print('identical',digest(output))
        else:
            with (args.folder/'result.json').open('xb') as f:
                f.write(output)
            print(digest(output))
