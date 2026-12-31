import random
import sys
from protocol import *


def role_rows(rows,arm='full'):
    return [r for r in rows if r['front']=='source' and r['layer']=='role' and r['arm']==arm]


def rankings(rows,arm='full'):
    frozen = {}
    for family in sorted({r['family'] for r in rows}):
        scores = {r['id']:r['confidence'] for r in role_rows(rows,arm) if r['family']==family}
        shuffled = sorted(scores)
        random.Random(3401).shuffle(shuffled)
        frozen[family] = dict(random=shuffled,
                              confidence=sorted(scores,key=lambda k:(-scores[k],k)))
    return frozen


def threshold_report(rows,gold,t):
    output = {}
    for family in gold:
        selected = [(truth(r,gold),r['pred'] if r['confidence']>=t else None)
                    for r in rows if r['family']==family]
        output[family] = metrics(selected)
    return output


def select_threshold(rows,gold):
    valid = []
    for i in range(101):
        grouped = threshold_report(rows,gold,i/100)
        if all((v['coverage'] or 0)>=.8 for v in grouped.values()):
            valid.append(i/100)
    return dict(threshold=max(valid,default=0),eligible=bool(valid),seed=3401)


def ranked(m,facts):
    rows,arms,notes = ablate(m,facts)
    notes['ranking'] = rankings(rows)
    return rows,arms,notes


def inspect(folder,pin):
    rows,gold = opened(folder,pin)
    seal = read(folder/'seal.json')
    orders = seal['notes']['ranking']
    if rankings(rows)!=orders:
        raise ValueError('order changed')
    import risk
    import evidence as diagnostics
    full = role_rows(rows)
    dev = folder.name=='dev'
    decision = (select_threshold(full,gold) if dev else
                read(folder.parent/'dev/result.json')['decision'])
    curve = risk.evaluate(full,gold)
    for family,d in curve['families'].items():
        for policy,order in orders[family].items():
            known = [k for k in order if gold[family][k] is not None]
            for point in d[policy]:
                if set(known[:point['k']])!=set(point['accepted']):
                    raise ValueError('order mismatch '+family)
    features = [r for r in rows if r['front']=='source' and r['layer']=='role' and
                (r['arm']=='full' or r['arm'].startswith('only_'))]
    return dict(decision=decision,thresholdMetrics=threshold_report(full,gold,decision['threshold']),
                risk=curve,diagnostics=diagnostics.analyze(features,gold))


if __name__=='__main__':
    split,action,*args = sys.argv[1:]
    if split not in ('dev','eval'):
        raise ValueError(split)
    folder = HOME/'p34'/split
    if action=='register':
        sources = ['selective.py','p34-registration.md','risk.py','evidence.py']
        if split=='eval':
            sources += ['p34/dev/result.json','p34/dev/seal.json']
        print(register(folder,'base',DEV if split=='dev' else EVAL,sources))
    elif action=='fit':
        print(fit(folder,*args))
    elif action=='blind':
        print(blind(folder,*args,ranked))
    elif action in ('score','check'):
        result = inspect(folder,*args)
        path = folder/'result.json'
        if action=='score':
            write(path,result)
        elif result!=read(path):
            raise ValueError('replay mismatch')
        print(checksum(path),result['decision'],result['risk']['targetMeans'])
    else:
        raise ValueError(action)
