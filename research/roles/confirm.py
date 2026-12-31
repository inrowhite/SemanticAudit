"""P35-v1. Independent family registration, frozen model import and sealed replay."""
import sys
from protocol import *
from study import benchmark,summarize
from selective import rankings,role_rows,threshold_report

FRESH = ('FreshA','FreshB')
OUT = HOME/'p35'
MODEL = '1aa7f69af27f3af5bcd4464bade65cf47a0a32e4a16230b3dc9ab01238d4e9cf'
DEV_SCORE = '00b30e85c41ec8859d64f04d50525a95ea097fbea29ad60ff6709e735fa2ba8b'


def validate_holdout(previous,new):
    validate_split(previous,TRAIN+DEV+EVAL)
    validate_split(new,FRESH)
    validate_split(previous|new,TRAIN+DEV+EVAL+FRESH)
    metadata = read(HOME/'variants.json')
    shapes = {v['ast'] for f in previous.values() for k,v in f['source'].items() if k not in metadata['controls']}
    for family,f in new.items():
        current = {v['ast'] for k,v in f['source'].items() if k not in metadata['controls']}
        if current & shapes:
            raise ValueError('operation overlap '+family)
        shapes.update(current)
        for names in metadata['triples']:
            variants = [{k:v for k,v in f['source'][name].items() if k!='name'} for name in names]
            if variants[1:]!=variants[:1]*2:
                raise ValueError('non-name confound '+family)


def freeze():
    verify(HOME/'p32/model.json',MODEL)
    verify(HOME/'p34/dev/result.json',DEV_SCORE)
    validate_holdout(read(HOME/'base-facts.json'),read(HOME/'fresh-facts.json'))
    if read(DATA/'fresh/gold.json')!=read(HOME/'second.json'):
        raise ValueError('unresolved annotation dispute')
    sources = ['p35-registration.md','second.json','confirm.py','baselines.py','study.py',
               'selective.py','risk.py','p34/dev/result.json','p32/model.json','p34-registration.md']
    pin = register(OUT,'fresh',FRESH,sources,dict(model=MODEL,dev=DEV_SCORE,seed=3401))
    verify(OUT/'fit.json',checksum(HOME/'p32/fit.json'))
    write(OUT/'model.json',read(HOME/'p32/model.json'))
    verify(OUT/'model.json',MODEL)
    return pin


def execute(m,facts):
    rows,arms,notes = ablate(m,facts)
    extra,methods,missing = benchmark(m,facts)
    for front in FRONTS:
        arms[front] = sorted(list(arms[front])+methods[front])
    notes.update(unavailable=missing,ranking=rankings(rows))
    return rows+extra,arms,notes


def final_score(pin):
    import risk
    rows,gold = opened(OUT,pin)
    result = summarize(rows,gold)
    orders = read(OUT/'seal.json')['notes']['ranking']
    if rankings(rows)!=orders:
        raise ValueError('ranking drift')
    full = role_rows(rows)
    result['risk'] = risk.evaluate(full,gold)
    decision = read(HOME/'p34/dev/result.json')['decision']
    result['thresholdMetrics'] = threshold_report(full,gold,decision['threshold'])
    result['roleByFamily'] = aggregate([r for r in rows if r['layer']=='role'],
                                       gold,['front','arm','family','variant'])
    comparison = {}
    for family in FRESH:
        def site(arm):
            g = result['families']['source:'+arm+':site:'+family]
            return dict(fp1000=1000*g['fp']/(g['total']-g['unknown']),
                        recall=g['recall'],coverage=g['coverage'],precision=g['precision'])
        comparison[family] = {arm:site(arm) for arm in ['full','exact','tfidf','no_verify','behavior']}
    result['siteComparison'] = comparison
    return result


def scope(original,current,opened_already):
    if original==current:
        return 'registered'
    return 'exploratory_new_holdout_required' if opened_already else 'refreeze_before_fit'


if __name__=='__main__':
    action,*args = sys.argv[1:]
    if action=='register':
        print(freeze())
    elif action=='blind':
        print(blind(OUT,*args,MODEL,execute))
    elif action in ('score','check'):
        target = OUT/'result.json'
        result = final_score(*args)
        if action=='score':
            write(target,result)
        elif result!=read(target):
            raise ValueError('score drift')
        print(checksum(target))
    else:
        raise ValueError(action)
