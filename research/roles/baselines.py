"""P33 comparisons on the frozen RoleTree counter grammar."""
from collections import Counter
import math

if __package__:
    from . import core
else:
    import core

ARMS = ("exact", "tfidf", "sparse", "ast", "graph", "behavior", "combined")


def _grams(name):
    text = "^" + name.lower() + "$"
    return Counter(text[i:i+n] for n in (2, 3, 4) for i in range(len(text)-n+1))


def _tfidf(names):
    df = Counter()
    for name in names:
        df.update(_grams(name).keys())
    idf = {term: 1 + math.log((len(names)+1)/(freq+1)) for term, freq in df.items()}

    def vector(name):
        return {t: count*idf[t] for t, count in _grams(name).items() if t in idf}

    return vector


# RoleTree emits preorder without delimiters. Only single-statement counter
# bodies admit this fixed arity reconstruction. Type and literal values are
# attached attributes, not extra tree nodes.
_ARITY = {
    "BLOCK": 1, "EXPRESSION_STATEMENT": 1, "VARIABLE": 3, "MODIFIERS": 0,
    "PRIMITIVE_TYPE": 0, "INT_LITERAL": 0, "IDENTIFIER": 0, "MEMBER_SELECT": 1,
    "ASSIGNMENT": 2, "PLUS_ASSIGNMENT": 2, "MINUS_ASSIGNMENT": 2,
    "PLUS": 2, "MINUS": 2, "MULTIPLY": 2, "UNARY_PLUS": 1, "UNARY_MINUS": 1,
    "POSTFIX_INCREMENT": 1, "POSTFIX_DECREMENT": 1,
    "PREFIX_INCREMENT": 1, "PREFIX_DECREMENT": 1,
}


def _tree(text, graph):
    tokens = iter(text.split())
    counts = Counter()
    parents = [None]
    while parents:
        parent = parents.pop()
        node = next(tokens, None)
        if node not in _ARITY or (parent is None and node != "BLOCK"):
            raise ValueError(f"unsupported AST node {node}")
        if node in ("PRIMITIVE_TYPE", "INT_LITERAL"):
            allowed = {"INT"} if node == "PRIMITIVE_TYPE" else {"0", "1"}
            if next(tokens, None) not in allowed:
                raise ValueError("invalid AST attribute")
        if not graph:
            counts[node] += 1
        elif parent is not None:
            counts[parent, node] += 1
        parents.extend([node] * _ARITY[node])
    if next(tokens, None) is not None:
        raise ValueError("extra AST nodes")
    return counts


def classify(arm, features, anchors):
    """Return direction and absolute margin. References are train anchors only."""
    if arm not in ARMS:
        raise ValueError("unknown baseline " + str(arm))
    if Counter(y for y, _ in anchors) != {True: 2, False: 2}:
        raise ValueError("expected frozen direction anchors")
    if arm in ("sparse", "behavior", "combined"):
        channels = {"sparse": ["name", "field", "type", "context"],
                    "behavior": ["behavior"], "combined": core.schemes(anchors)["full"]}
        pred, margin = core.predict(features, anchors, channels[arm])
        return pred, min(1., margin) if pred is not None else 0.

    if arm == "exact":
        similarities = [float(features["name"] == ref["name"]) for _, ref in anchors]
    else:
        if arm == "tfidf":
            key = "name"
            vector = _tfidf([ref[key] for _, ref in anchors])
        else:
            key = "ast"
            if key not in features or any(key not in ref for _, ref in anchors):
                raise ValueError("AST unavailable")
            def vector(text):
                return _tree(text, graph=arm == "graph")
        query = vector(features[key])
        similarities = [core.cosine(query, vector(ref[key])) for _, ref in anchors]
    diff = math.fsum(s if y else -s for s, (y, _) in zip(similarities, anchors)) / 2
    return (diff > 0, min(1., abs(diff))) if abs(diff) > 1e-10 else (None, 0.)
