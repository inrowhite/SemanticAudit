package org.semanticaudit.bytecode;

import java.util.*;
import org.springframework.asm.*;
import static org.springframework.asm.Opcodes.*;

// Positions are instruction ordinals. Exception successors are represented as ranges.
final class BytecodeFlow extends MethodVisitor {
    record Invoke(int position, String target) {}
    record Range(int from, int until, int handler) {}
    record Graph(int instructions, BitSet stops, Map<Integer,Set<Integer>> jumps, List<Range> handlers) {
        int normalEdges() {
            return instructions - stops.cardinality() + jumps.values().stream().mapToInt(Set::size).sum();
        }
    }
    private record Catch(Label start, Label end, Label target) {}
    private final Map<Label,Integer> labels = new IdentityHashMap<>();
    private final Map<Integer,Set<Label>> branches = new HashMap<>();
    private final List<Catch> catches = new ArrayList<>();
    private final BitSet stops = new BitSet();
    private int pc;
    final List<Invoke> calls = new ArrayList<>();
    final List<String> lambdaTargets = new ArrayList<>();
    boolean code, lines, legacy;
    int dynamic, annotations;

    int instructionCount() { return pc; }
    boolean hasHandlers() { return !catches.isEmpty(); }
    BytecodeFlow() { super(ASM9); }
    @Override public void visitCode() { code = true; }
    @Override public AnnotationVisitor visitAnnotation(String d, boolean visible) { annotations++; return null; }
    @Override public void visitLineNumber(int line, Label l) { lines = true; }
    @Override public void visitLabel(Label label) { labels.put(label,pc); }
    @Override public void visitInsn(int op) {
        if (op == ATHROW || op >= IRETURN && op <= RETURN) stops.set(pc);
        pc++;
    }
    @Override public void visitIntInsn(int op,int operand) { pc++; }
    @Override public void visitVarInsn(int op,int slot) { if (op == RET) legacy = true; pc++; }
    @Override public void visitTypeInsn(int op,String type) { pc++; }
    @Override public void visitFieldInsn(int op,String owner,String name,String desc) { pc++; }
    @Override public void visitMethodInsn(int op,String owner,String name,String desc,boolean itf) {
        calls.add(new Invoke(pc++,org.semanticaudit.ir.Structure.id(owner,name,desc)));
    }
    @Override public void visitInvokeDynamicInsn(String name,String desc,Handle bootstrap,Object... args) {
        if (bootstrap.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                && (bootstrap.getName().equals("metafactory") || bootstrap.getName().equals("altMetafactory"))
                && args.length >= 2 && args[1] instanceof Handle impl && impl.getName().startsWith("lambda$"))
            lambdaTargets.add(org.semanticaudit.ir.Structure.id(impl.getOwner(),impl.getName(),impl.getDesc()));
        dynamic++;
        pc++;
    }
    @Override public void visitLdcInsn(Object value) { pc++; }
    @Override public void visitIincInsn(int slot,int increment) { pc++; }
    @Override public void visitMultiANewArrayInsn(String desc,int dimensions) { pc++; }
    @Override public void visitJumpInsn(int op,Label target) {
        if (op == JSR) legacy = true;
        if (op == GOTO) stops.set(pc);
        branches.put(pc++,Set.of(target));
    }
    private void selection(Label fallback, Label[] targets) {
        var unique = new HashSet<>(Arrays.asList(targets));
        unique.add(fallback);
        stops.set(pc);
        branches.put(pc++,unique);
    }
    @Override public void visitLookupSwitchInsn(Label fallback,int[] keys,Label[] targets) {
        selection(fallback,targets);
    }
    @Override public void visitTableSwitchInsn(int min,int max,Label fallback,Label... targets) {
        selection(fallback,targets);
    }
    @Override public void visitTryCatchBlock(Label start,Label end,Label target,String type) {
        catches.add(new Catch(start,end,target));
    }
    private int position(Label l, boolean end) {
        Integer n = labels.get(l);
        if (n == null || n > pc || !end && n == pc) throw new IllegalArgumentException("Invalid branch");
        return n;
    }
    Graph graph() {
        if (legacy || pc == 0 || !stops.get(pc-1)) throw new IllegalArgumentException("Incomplete flow");
        var jumps = new HashMap<Integer,Set<Integer>>();
        branches.forEach((from,targets) -> {
            var destinations = new HashSet<Integer>();
            for (var target : targets) {
                int to = position(target,false);
                if (stops.get(from) || to != from+1) destinations.add(to);
            }
            jumps.put(from,Set.copyOf(destinations));
        });
        var ranges = new ArrayList<Range>();
        for (var c : catches) {
            var r = new Range(position(c.start,false),position(c.end,true),position(c.target,false));
            if (r.from >= r.until) throw new IllegalArgumentException("Invalid handler");
            ranges.add(r);
        }
        return new Graph(pc,stops,jumps,List.copyOf(ranges));
    }
}
