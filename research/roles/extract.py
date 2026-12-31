"""Extract only named, synthetic counter snippets. Never execute a fixture."""
from pathlib import Path
from tempfile import TemporaryDirectory
import json
import os
import re
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
JDK = ROOT / ".semantic-audit/tools/jdk21.0.13_1/bin"
BASE = (("TrainA", "TrainB"), ("DevA", "DevB"), ("EvalA", "EvalB"))


def need(ok, what):
    if not ok:
        raise ValueError(what)


def command(tool, *args):
    env = {k: v for k, v in os.environ.items() if k.upper() not in {
        "CLASSPATH", "JDK_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS", "_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS"}}
    return subprocess.check_output([JDK / (tool + ".exe" if os.name == "nt" else tool), *args],
                                   env=env, encoding="utf-8")


def direction(body, field):
    x = r"(?:this\.)?" + field
    if re.fullmatch(r"int copy = [+-]?" + x + r"(?: [+-] 0| \* 1)?;", body):
        return "read"
    for op, result in ((r"\+", "increase"), ("-", "decrease")):
        if re.fullmatch(fr"(?:{x}{op}{op}|{op}{op}{x}|{x} {op}= 1|{x} = {x} {op} 1);", body):
            return result
    raise ValueError("unsupported counter operation: " + body)


def site(body, field):
    parts = body.split("; ", 1)
    contexts = {f"int n = {field}": "load field", f"int n = this.{field}": "load member",
                f"int n = {field} + 1": "load field plus", f"int n = -{field}": "load field negate",
                "boolean allowed = ok": "load flag"}
    context = contexts.get(parts[0], "empty prefix")
    if parts[0] in contexts:
        body = parts[1]
    match = re.fullmatch(r"([A-Za-z]+)\(\);(.*)", body)
    need(match, "unsupported first call: " + body)
    first, tail = match.groups()
    calls = [first]
    path = "missing"
    if tail:
        match = re.fullmatch(r" (other\.|if \(ok\) )?([A-Za-z]+)\(\);( else \2\(\);)?", tail)
        need(match, "unsupported continuation: " + tail)
        prefix, last, otherwise = match.groups()
        path = {None: "same", "other.": "other", "if (ok) ": "conditional"}[prefix]
        calls.append(last)
        if otherwise:
            need(path == "conditional", "else without if")
            path = "both"
            calls.append(last)
    return dict(first=first, calls=calls, path=path), context


def source(text, family):
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    need(lines[0] == f"final class {family} {{" and lines[-1] == "}", family)
    m = re.fullmatch(r"int ([A-Za-z]+);", lines[1])
    need(m, "expected one integer field")
    field = m[1]
    ops, sites, contexts = {}, {}, set()
    i = 2
    while i < len(lines) - 1:
        line = lines[i]
        m = re.fullmatch(fr"void (s\d+)\({family} other, boolean ok\) {{ (.+) }}", line)
        if m:
            need(m[1] not in sites, "duplicate site " + m[1])
            sites[m[1]], prefix = site(m[2], field)
            contexts.add(prefix)
            i += 1
            continue
        doc = re.fullmatch(r"/\*\* ([A-Za-z .]+) \*/", line)
        need(doc and i + 2 < len(lines) - 1, "expected doc: " + line)
        comment = re.fullmatch(r"// ([A-Za-z .]+)", lines[i + 1])
        op = re.fullmatch(r"void ([A-Za-z]+)\(\) \{ (.+) \}", lines[i + 2])
        need(comment and op and op[1] not in ops, "invalid operation: " + lines[i + 2])
        ops[op[1]] = dict(name=op[1], field=field, type="void()", behavior=direction(op[2], field),
                          comment=comment[1], doc=doc[1])
        i += 3
    need(ops and len(contexts) == 1, "missing or mixed context")
    need(all(set(s["calls"]) <= ops.keys() for s in sites.values()), "unresolved operation")
    for row in ops.values():
        row["context"] = next(iter(contexts))
    return ops, sites


def bytecode(dump, family):
    # The only allowed class declaration and signatures are checked before compilation.
    field = re.search(r"^  int ([A-Za-z]+);$", dump, re.M)
    need(field, "missing class field")
    operations, contexts, sites = {}, set(), {}
    for method, args, body in re.findall(r"^  void (\w+)\((.*?)\);\n    Code:\n((?: +\d+:.*\n)+)", dump, re.M):
        ins = re.findall(r"^\s*\d+:\s+(\w+)", body, re.M)
        if args:
            need(args == family + ", boolean", "unexpected signature: " + args)
            calls = re.findall(r"// Method (\w+):\(\)V", body)
            need(calls and "invokevirtual" in ins, "missing calls")
            prefix = tuple(ins[:ins.index("invokevirtual") - 1])
            contexts.add({(): "empty prefix", ("aload_0", "getfield", "istore_3"): "load field",
                          ("iload_2", "istore_3"): "load flag",
                          ("aload_0", "getfield", "iconst_1", "iadd", "istore_3"): "load field plus",
                          ("aload_0", "getfield", "ineg", "istore_3"): "load field negate"}[prefix])
            sites[method] = calls
            continue
        need(f"// Field {field[1]}:I" in body and "getfield" in ins, "missing operation field")
        behavior = "read"
        if "putfield" in ins:
            need(ins[-2:] == ["putfield", "return"] and ins[-4] == "iconst_1", "unsupported update")
            behavior = {"iadd": "increase", "isub": "decrease"}[ins[-3]]
        operations[method] = dict(name=method, field=field[1], type="void()", behavior=behavior)
    need(operations and len(contexts) == 1, "missing bytecode operation or context")
    for row in operations.values():
        row["context"] = next(iter(contexts))
    return operations, sites


def extract(folder="base", groups=BASE):
    fixtures = ROOT / "fixtures/role-study"
    need(re.fullmatch(r"[A-Za-z0-9_-]+", folder), "invalid folder")
    result = {}
    with TemporaryDirectory(dir=ROOT / "target") as tmp:
        command("javac", "-proc:none", "-g:none", "-d", tmp, HERE / "RoleTree.java")
        for index, group in enumerate(groups):
            out = Path(tmp) / str(index)
            out.mkdir()
            files = []
            for name in group:
                need(re.fullmatch(r"[A-Za-z][A-Za-z0-9]*", name) and name not in result, name)
                file = fixtures / folder / (name + ".java")
                need(file.resolve() == file.absolute(), "unexpected source link")
                text = file.read_text(encoding="utf-8")
                ops, sites = source(text, name)
                # Stage exactly the validated bytes in the isolated group.
                staged = out / file.name
                staged.write_text(text, encoding="utf-8")
                files.append(staged)
                result[name] = dict(source=ops, sites=sites)
            command("javac", "-proc:none", "-g:none", "--release", "17", "-classpath", out,
                    "-sourcepath", out, "-d", out, *files)
            trees = command("java", "-cp", tmp, "RoleTree", *files)
            for line in trees.splitlines():
                name, method, value = line.split(" ", 2)
                if method == "*":
                    result[name]["tree"] = value
                else:
                    result[name]["source"][method]["ast"] = value
            for name in group:
                family = result[name]
                dump = command("javap", "-c", "-p", "-classpath", out, name)
                ops, calls = bytecode(dump, name)
                need("tree" in family and ops.keys() == family["source"].keys(), name + ": members")
                for method, row in ops.items():
                    actual = family["source"][method]
                    need("ast" in actual and row["behavior"] == actual["behavior"], name + "." + method)
                need(calls == {k: s["calls"] for k, s in family["sites"].items()}, name + ": calls")
                family["bytecode"] = ops
    return result


if __name__ == "__main__":
    data = extract()
    (HERE / "base-facts.json").write_text(json.dumps(data, indent=2, sort_keys=True) + "\n",
                                          encoding="utf-8", newline="\n")
