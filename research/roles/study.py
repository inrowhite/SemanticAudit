"""P33, paired methods on the P32 split. Run with distinct stage commands."""
import sys
from protocol import *
from baselines import classify

COMMON = ['exact','tfidf','sparse','behavior','combined']
ARMS = {'source':COMMON+['ast','graph'], 'bytecode':COMMON}
FOLDER = HOME/'p33'
NOTES = {'pretrained':'not_run: no approved offline weights with digest and licensing',
         'bytecode:ast':'not_run: no source tree','bytecode:graph':'not_run: requires source tree'}


def run_arm(m,facts,front,arm):
    if arm=='pretrained':
        raise ValueError(NOTES[arm])
    if arm not in ARMS[front]:
        raise ValueError('unavailable '+front+arm)
    anchors = m['anchors'][front]
    rows = []
    for family,f in sorted(facts.items()):
        roles = {k:classify(arm,v,anchors) for k,v in f[front].items()}
        rows.extend(units(family,f,front,arm,roles,m['frequencies']))
    return rows


def benchmark(m,facts):
    if m['train']!=list(TRAIN):
        raise ValueError('training families')
    rows = []
    for front,arms in ARMS.items():
        for arm in arms:
            rows.extend(run_arm(m,facts,front,arm))
    return rows,ARMS,NOTES


def summarize(rows,gold):
    res = compare(rows,gold)
    res['buckets'] = aggregate(rows,gold,['front','arm','layer','bucket'])
    res['missingBuckets'] = {k:'no complete signatures in this frequency range'
                             for k in ['0','1-5','6-20','21+'] if not any(r['bucket']==k for r in rows)}
    return res


def main():
    action,*args = sys.argv[1:]
    if action=='register':
        print(register(FOLDER,'base',EVAL,['study.py','baselines.py','p33-registration.md']))
    elif action=='fit':
        print(fit(FOLDER,*args))
    elif action=='blind':
        print(blind(FOLDER,*args,benchmark))
    elif action in ('check','score'):
        print(score(FOLDER,*args,summarize,action=='check'))
    else:
        raise ValueError(action)


if __name__=='__main__':
    main()
