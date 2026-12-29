package org.semanticaudit.bytecode;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.asm.Label;
import static org.springframework.asm.Opcodes.*;
import static org.junit.jupiter.api.Assertions.*;

class BytecodeFlowTest {
    @Test void backEdgeAndExclusiveExceptionRange() {
        var flow = new BytecodeFlow();
        var head = new Label();
        var exit = new Label();
        var handler = new Label();
        flow.visitTryCatchBlock(head,exit,handler,null);
        flow.visitLabel(head);
        flow.visitVarInsn(ILOAD,0);
        flow.visitJumpInsn(IFEQ,exit);
        flow.visitJumpInsn(GOTO,head);
        flow.visitLabel(exit);
        flow.visitInsn(RETURN);
        flow.visitLabel(handler);
        flow.visitInsn(ATHROW);
        var graph = flow.graph();
        assertEquals(Map.of(1,Set.of(3),2,Set.of(0)),graph.jumps());
        assertEquals(4,graph.normalEdges());
        assertEquals(List.of(new BytecodeFlow.Range(0,3,4)),graph.handlers());
    }

    @Test void switchesCoalesceDestinationsAndNeverFallThrough() {
        var flow = new BytecodeFlow();
        var shared = new Label();
        var fallback = new Label();
        flow.visitTableSwitchInsn(1,2,fallback,shared,shared);
        flow.visitLabel(shared);
        flow.visitInsn(RETURN);
        flow.visitLabel(fallback);
        flow.visitInsn(RETURN);
        assertEquals(Set.of(1,2),flow.graph().jumps().get(0));
        assertEquals(2,flow.graph().normalEdges());
    }

    @Test void rejectUnresolvedLabelsAndSubroutines() {
        var flow = new BytecodeFlow();
        flow.visitJumpInsn(GOTO,new Label());
        assertThrows(IllegalArgumentException.class,flow::graph);
        var legacy = new BytecodeFlow();
        legacy.visitVarInsn(RET,1);
        legacy.visitInsn(RETURN);
        assertThrows(IllegalArgumentException.class,legacy::graph);
    }
}
