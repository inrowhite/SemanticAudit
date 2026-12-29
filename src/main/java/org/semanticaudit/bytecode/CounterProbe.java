package org.semanticaudit.bytecode;

import java.util.*;
import org.semanticaudit.semantic.CounterBehavior.*;
import org.springframework.asm.*;
import static org.springframework.asm.Opcodes.*;

// Accept whole instruction sequences only. Unrecorded instructions still advance BytecodeFlow's pc.
final class CounterProbe extends MethodVisitor {
    private record Step(int opcode, int local, String ref, String desc) {}
    record Forward(String target,List<Integer> arguments) {}
    private final List<Step> steps = new ArrayList<>();
    private final BytecodeFlow flow;
    private final int access;
    private final String owner, descriptor;
    private final Map<Integer,Integer> parameters = new HashMap<>();
    private final Set<String> fields;
    private boolean overflow;
    Forward forward;

    CounterProbe(BytecodeFlow flow, String owner, Set<String> fields, int access, String descriptor) {
        super(ASM9,flow);
        this.flow = flow;
        this.access = access;
        this.owner = owner;
        this.fields = fields;
        this.descriptor = descriptor;
        int local = (access & ACC_STATIC)==0 ? 1 : 0;
        int index = 0;
        for (var t : Type.getArgumentTypes(descriptor)) {
            if (t.getSort()==Type.OBJECT) parameters.put(local,index);
            local += t.getSize();
            index++;
        }
    }

    private void record(Step step) {
        if (steps.size()==32) overflow = true;
        else steps.add(step);
    }
    @Override public void visitInsn(int op) {
        record(new Step(op,-1,null,null));
        super.visitInsn(op);
    }
    @Override public void visitVarInsn(int op,int local) {
        record(new Step(op,local,null,null));
        super.visitVarInsn(op,local);
    }
    @Override public void visitFieldInsn(int op,String type,String name,String desc) {
        record(new Step(op,-1,type.replace('/','.')+"#"+name,desc));
        super.visitFieldInsn(op,type,name,desc);
    }
    @Override public void visitMethodInsn(int op,String type,String name,String desc,boolean itf) {
        record(new Step(op,-1,org.semanticaudit.ir.Structure.id(type,name,desc),desc));
        super.visitMethodInsn(op,type,name,desc,itf);
    }
    private boolean op(int at,int opcode) { return steps.get(at).opcode==opcode; }

    View finish() {
        if (!flow.code) return View.skip("no_body");
        if (overflow) return View.skip("instruction_limit");
        int n = steps.size();
        if (flow.hasHandlers() || flow.instructionCount()!=n) return View.skip("nonlinear_or_unsupported");
        if (n==3 && (access & ACC_STATIC)==0 && op(0,ALOAD) && steps.getFirst().local==0 && op(1,GETFIELD)) {
            var field = steps.get(1);
            boolean wide = field.desc.equals("J");
            if (fields.contains(field.ref+":"+field.desc) && descriptor.equals("()"+field.desc)
                    && op(2,wide ? LRETURN : IRETURN))
                return new View(new Effect(field.ref,wide ? "long" : "int",-1,0,List.of()),null);
        }
        if ((access & (ACC_PRIVATE|ACC_FINAL|ACC_STATIC))==0) return View.skip("overridable");
        if (!descriptor.endsWith(")V") || n<3 || !op(n-1,RETURN)) return View.skip("unsupported_return");
        if (op(n-2,INVOKESTATIC)) {
            var call = steps.get(n-2);
            var args = new ArrayList<Integer>();
            if (!call.ref.startsWith(owner+"#") || !call.desc.endsWith(")V")
                    || Type.getArgumentTypes(call.desc).length!=n-2) return View.skip("unsupported_delegate");
            for (int i=0;i<n-2;i++) {
                var slot = parameters.get(steps.get(i).local);
                if (!op(i,ALOAD) || slot==null) return View.skip("unbound_argument");
                args.add(slot);
            }
            forward = new Forward(call.ref,List.copyOf(args));
            return View.skip("unresolved_delegate");
        }
        if (n!=7 || !op(0,ALOAD) || !op(2,GETFIELD) || !op(5,PUTFIELD))
            return View.skip("not_single_write");
        var slot = parameters.get(steps.getFirst().local);
        if (slot==null || !(op(1,DUP) || op(1,ALOAD) && steps.get(1).local==steps.getFirst().local))
            return View.skip("receiver_mismatch");
        var field = steps.get(2);
        var write = steps.get(5);
        if (!field.ref.equals(write.ref) || !field.desc.equals(write.desc)
                || !fields.contains(field.ref+":"+field.desc)) return View.skip("field_mismatch");
        boolean wide = field.desc.equals("J");
        if (!op(3,wide ? LCONST_1 : ICONST_1)) return View.skip("non_unit");
        int delta = op(4,wide ? LADD : IADD) ? 1 : op(4,wide ? LSUB : ISUB) ? -1 : 0;
        if (delta==0) return View.skip("unsupported_arithmetic");
        return new View(new Effect(field.ref,wide ? "long" : "int",slot,delta,List.of()),null);
    }

    static final class Index {
        final SortedMap<String,View> views = new TreeMap<>();
        final Map<String,Forward> pending = new TreeMap<>();
        int generated;

        void add(String id,int access,CounterProbe probe) {
            if ((access & (ACC_SYNTHETIC|ACC_BRIDGE))!=0) { generated++; return; }
            if (id.contains("#<")) return;
            views.put(id,probe.finish());
            if (probe.forward!=null) pending.put(id,probe.forward);
        }
        void compose() {
            for (int depth=0; depth<16; depth++) {
                var next = new TreeMap<String,View>();
                for (var item : pending.entrySet()) {
                    var call = item.getValue();
                    View inner = views.get(call.target);
                    if (inner==null || inner.effect()==null) continue;
                    Effect e = inner.effect();
                    if (e.slot()<0 || e.slot()>=call.arguments.size()) continue;
                    var chain = new ArrayList<String>();
                    chain.add(call.target);
                    chain.addAll(e.chain());
                    next.put(item.getKey(),new View(new Effect(e.field(),e.type(),
                            call.arguments.get(e.slot()),e.delta(),chain),null));
                }
                if (next.isEmpty()) break;
                views.putAll(next);
                pending.keySet().removeAll(next.keySet());
            }
            for (var id : pending.keySet()) views.put(id,View.skip("unresolved_or_depth_limit"));
        }
    }
}
