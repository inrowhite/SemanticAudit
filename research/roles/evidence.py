"""Compact paired binary evidence audit. Correlations describe only these labels."""
import math
from itertools import combinations
from core import truth,metrics


def correlation(x,y):
    n = len(x)
    num = n*sum(i*j for i,j in zip(x,y))-sum(x)*sum(y)
    vx = n*sum(i*i for i in x)-sum(x)**2
    vy = n*sum(i*i for i in y)-sum(y)**2
    if min(vx,vy)<1e-12:
        return dict(n=n,value=None,reason='insufficient variation')
    return dict(n=n,value=num/math.sqrt(vx*vy),reason=None)


def analyze(rows,gold):
    by = {}
    for r in rows:
        y = truth(r,gold)
        if y is not None:
            by.setdefault(r['arm'],{})[r['family']+'.'+r['id']] = (y,r['pred'],r['confidence'])
    arms,phi,correct = {},{},{}
    for key,u in sorted(by.items()):
        correct[key] = [u[i][0]==u[i][1] for i in sorted(u)]
        errors = {i:s for i,(y,p,s) in u.items() if p is not None and y!=p}
        judged = [(s,y==p) for y,p,s in u.values() if p is not None]
        bins = {str(i):metrics([(y,p) for y,p,s in u.values() if min(int(4*s),3)==i])
                for i in range(4)}
        arms[key] = dict(known=len(u),correct=sum(correct[key]),bins=bins,
                         margin_correlation=correlation([s for s,_ in judged],[v for _,v in judged]),
                         high_confidence_errors={i:s for i,s in errors.items() if s>=.75},
                         reverse_errors=errors)
    for a,b in combinations(sorted(by),2):
        if by[a].keys()!=by[b].keys():
            raise ValueError('unpaired')
        phi[a+':'+b]=correlation(correct[a],correct[b])
    return dict(arms=arms,phi=phi,calibration=dict(value=None,reason='margin_not_probability'))
