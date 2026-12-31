"""Curator-side tools for baseline-v1. Never execute input snippets."""
import ast
import json
from hashlib import sha256
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'fixtures/baseline'
PURPOSE = {'fit':'train', 'tune':'dev', 'blind':'holdout'}
LOCK = ROOT/'manifest.json'


def digest(data):
    return sha256(data).hexdigest()


def encode(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True, indent=2)+'\n').encode()


def describe(key, raw, plan):
    family, split, equivalent, variant = plan
    tree = ast.parse(raw, filename=key+'.txt', feature_version=(3, 11))
    definitions = {n.name: len(n.args.args) for n in tree.body}
    # All defined signatures, including operations with no call sites.
    public = sorted(f'{name}/{arity}' for name, arity in definitions.items())

    for node in ast.walk(tree):
        if isinstance(node,ast.FunctionDef):
            node.name = '_'
        elif isinstance(node,ast.Name):
            node.id = '_'
        elif isinstance(node,ast.arg):
            node.arg = '_'
        elif isinstance(node,ast.Attribute):
            node.attr = '_'
    return dict(id=key, path=key+'.txt', family=family, split=split,
                equivalent=equivalent, variant=variant, public=public,
                sha256=digest(raw), tree=digest(ast.dump(tree).encode()))


def overlaps(rows, allowed=()):
    accepted = []
    for i, left in enumerate(rows):
        for right in rows[i+1:]:
            if left['split']==right['split']:
                continue
            pair = sorted([left['id'],right['id']])
            conflicts = [k for k in ('family','equivalent','sha256','tree') if left[k]==right[k]]
            if any(r['variant']=='rename:'+other['id'] for r,other in ((left,right),(right,left))):
                conflicts.append('variant')
            if conflicts:
                raise ValueError((pair,conflicts))
            for signature in sorted(set(left['public']) & set(right['public'])):
                if [pair,signature] not in allowed:
                    raise ValueError((pair,signature))
                accepted.append([pair,signature,'同名异义，操作体与调用模板见 README.md'])
    return accepted


def read_member(folder, name):
    path = folder/name
    if path.is_symlink() or not path.is_file():
        raise ValueError('missing or linked '+name)
    return path.read_bytes()


def rebuild(folder=ROOT):
    labels = read_member(folder,'labels.json')
    gold = json.loads(labels)
    config = json.loads(read_member(folder,'plan.json'))
    PLAN = config['members']
    if set(gold)!=set(PLAN):
        raise ValueError('labels.json members '+str(set(gold)^set(PLAN)))
    rows = []
    for key, plan in sorted(PLAN.items()):
        if set(gold[key])!={'role','rule','site','pair'}:
            raise ValueError('labels.json '+key)
        rows.append(describe(key,read_member(folder,key+'.txt'),plan))
    return dict(version='P30-v1', seed=None, method='fixed family allocation',
                source='original synthetic', license='local-research-only',
                labels=digest(labels), members=rows, allowed=overlaps(rows,config['allowed']))


def load_lock(lock):
    raw = lock.read_bytes()
    if digest(raw) != '52471ba05ee8ac83c6dd72517e1afbc71eb700a13e3c31c8e99f35176fbaae21':
        raise ValueError('manifest.json digest')
    return json.loads(raw)


def check(folder=ROOT, lock=LOCK):
    fixed = load_lock(lock)
    for row in fixed['members']:
        if digest(read_member(folder,row['path']))!=row['sha256']:
            raise ValueError('changed '+row['path'])
    if digest(read_member(folder,'labels.json'))!=fixed['labels']:
        raise ValueError('changed labels.json')
    if fixed!=rebuild(folder):
        raise ValueError('manifest membership or metadata mismatch')
    return fixed


def view(purpose, names, folder=ROOT, lock=LOCK, *, predictions=None, seal=None):
    """Export only checked bytes. Caller supplies a separately pinned prediction digest."""
    fixed = load_lock(lock)
    if purpose=='score':
        if not predictions or digest(predictions)!=seal:
            raise ValueError('unsealed predictions')
        expected = {'labels.json':fixed['labels']}
    else:
        split = PURPOSE[purpose]
        expected = {r['path']:r['sha256'] for r in fixed['members'] if r['split']==split}
    if sorted(names)!=sorted(expected):
        categories = {'label':'oracle','holdout':'distribution','patch':'patch',
                      'future':'future_commit'}
        categories.update({r['path'].lower():'holdout_member' for r in fixed['members'] if r['split']=='holdout'})
        violations = {name:next((v for k,v in categories.items() if k in name.lower()),
                                'unlisted') for name in names if name not in expected}
        raise ValueError((purpose,'invalid inputs',violations or 'missing/duplicate',names,sorted(expected)))
    exported = {}
    for name, checksum in expected.items():
        raw = read_member(folder,name)
        if digest(raw)!=checksum:
            raise ValueError('changed '+name)
        exported[name] = raw
    if purpose=='score':
        exported['predictions'] = predictions
    return exported


if __name__=='__main__':
    print(encode(check()).decode())
