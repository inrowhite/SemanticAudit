"""Management, fitting, blind inference and scoring run as distinct commands."""
import platform
from core import *


def register(folder, batch, evaluation, sources, extra=None):
    inputs = DATA/batch
    train_path = HOME/'base-facts.json'
    test_path = HOME/(batch+'-facts.json')
    train = read(train_path)
    validate_split(train,TRAIN+DEV+EVAL)
    test = read(test_path)
    if batch!='base':
        validate_split(test,evaluation)
        validate_split({**train,**test},TRAIN+DEV+EVAL+evaluation)
    files = [train_path,test_path,inputs/'gold.json',*(inputs/(k+'.java') for k in evaluation),
             *(DATA/'base'/(k+'.java') for k in TRAIN+DEV+EVAL),
             *(HOME/s for s in ('core.py','protocol.py','variants.json','RoleTree.java','extract.py',*sources))]
    record = {p.relative_to(HOME.parents[1]).as_posix():checksum(p) for p in files}
    for phase,names,data in [('fit',TRAIN,train),('blind',evaluation,test)]:
        write(folder/(phase+'.json'),{k:data[k] for k in names})
    write(folder/'registration.json',dict(inputs=record,batch=batch,train=TRAIN,
        evaluation=evaluation,python=platform.python_version(),seed=None,extra=extra,
        views={p:checksum(folder/(p+'.json')) for p in ('fit','blind')}))
    return checksum(folder/'registration.json')


def checked_registration(folder,pin):
    verify(folder/'registration.json',pin)
    return read(folder/'registration.json')


def view(folder,reg,kind):
    path = folder/(kind+'.json')
    verify(path,reg['views'][kind])
    rows = read(path)
    validate_split(rows,reg['train' if kind=='fit' else 'evaluation'])
    return rows


def fit(folder,pin):
    reg = checked_registration(folder,pin)
    frozen = model(view(folder,reg,'fit'))
    write(folder/'model.json',frozen)
    return checksum(folder/'model.json')


def check_units(rows,facts,arms):
    required = set()
    for front,names in arms.items():
        for family,f in facts.items():
            ops = sorted(f[front])
            for arm in names:
                for layer,ids in [('role',ops),('site',f['sites']),
                                  ('rule',['/'.join(x) for x in permutations(ops,2)]),
                                  ('pair',['/'.join(x) for x in combinations(ops,2)])]:
                    required.update((front,arm,family,layer,key) for key in ids)
    for r in rows:
        uid = tuple(r[k] for k in ['front','arm','family','layer','id'])
        if uid not in required or type(r['pred']) not in (bool,type(None)):
            raise ValueError('unexpected/duplicate '+str(uid))
        required.remove(uid)
    if required:
        raise ValueError('missing '+str(min(required)))


def blind(folder,pin,model_pin,runner):
    reg = checked_registration(folder,pin)
    verify(folder/'model.json',model_pin)
    m = read(folder/'model.json')
    if m['train']!=list(TRAIN):
        raise ValueError('training split')
    facts = view(folder,reg,'blind')
    rows,arms,notes = runner(m,facts)
    check_units(rows,facts,arms)
    write(folder/'predictions.json',rows)
    write(folder/'seal.json',dict(registration=pin,model=model_pin,arms=arms,notes=notes,
                                   predictions=checksum(folder/'predictions.json'),n=len(rows)))
    return checksum(folder/'seal.json')


def opened(folder,pin):
    verify(folder/'seal.json',pin)
    seal = read(folder/'seal.json')
    reg = checked_registration(folder,seal['registration'])
    for key,h in reg['inputs'].items():
        verify(HOME.parents[1]/key,h)
    verify(folder/'model.json',seal['model'])
    verify(folder/'predictions.json',seal['predictions'])
    rows = read(folder/'predictions.json')
    if len(rows)!=seal['n']:
        raise ValueError('prediction count')
    check_units(rows,view(folder,reg,'blind'),seal['arms'])
    gold = read(DATA/reg['batch']/'gold.json')
    return rows,{k:gold[k] for k in reg['evaluation']}


def score(folder,pin,scorer,check=False):
    result = scorer(*opened(folder,pin))
    target = folder/'result.json'
    if check:
        if read(target)!=result:
            raise ValueError('result mismatch')
    else:
        write(target,result)
    return checksum(target)


def ablate(m,facts):
    arms = {front:schemes(m['anchors'][front]) for front in FRONTS}
    notes = {front:{k:'not emitted by frontend' for k in FEATURES if k not in a['full']}
             for front,a in arms.items()}
    return list(infer(m,facts)),arms,notes


def main():
    import sys
    action,*args = sys.argv[1:]
    folder = HOME/'p32'
    if action=='register':
        print(register(folder,'base',EVAL,['p32-registration.md']))
    elif action=='fit':
        print(fit(folder,*args))
    elif action=='blind':
        print(blind(folder,*args,ablate))
    elif action in ('score','check'):
        print(score(folder,*args,compare,action=='check'))
    else:
        raise ValueError(action)


if __name__=='__main__':
    main()
