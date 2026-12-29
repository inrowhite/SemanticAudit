package org.semanticaudit.bytecode;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.semanticaudit.semantic.CounterBehavior;
import org.semanticaudit.semantic.CounterBehavior.*;
import org.springframework.asm.*;
import static org.springframework.asm.Opcodes.*;
import static org.junit.jupiter.api.Assertions.*;

class CounterProbeTest {
    private View write(int op, int second, String target, boolean extra) {
        var flow = new BytecodeFlow();
        var visitor = new CounterProbe(flow,"Meter",Set.of("Meter#a:I","Meter#b:I"),
                ACC_STATIC,"(JLMeter;LMeter;)V");
        visitor.visitCode();
        if (extra) visitor.visitIincInsn(4,1);
        visitor.visitVarInsn(ALOAD,2);
        visitor.visitVarInsn(ALOAD,second);
        visitor.visitFieldInsn(GETFIELD,"Meter","a","I");
        visitor.visitInsn(ICONST_1);
        visitor.visitInsn(op);
        visitor.visitFieldInsn(PUTFIELD,"Meter",target,"I");
        visitor.visitInsn(RETURN);
        visitor.visitEnd();
        return visitor.finish();
    }

    @Test void signedEffectsUseFormalPositionsNotJvmSlots() {
        var plus = write(IADD,2,"a",false);
        var minus = write(ISUB,2,"a",false);
        assertEquals(1,plus.effect().slot());
        assertEquals(1,plus.effect().delta());
        assertEquals(-1,minus.effect().delta());
        assertNotEquals(plus.effect().shape(),minus.effect().shape());
        var key = "Meter#run(JLMeter;LMeter;)V";
        var result = CounterBehavior.compare("source","jar",21,0,Map.of(key,plus),Map.of(key,minus));
        assertEquals("different",result.rows().getFirst().status());
        assertEquals(1.0,result.rows().getFirst().cosine(),1e-10);
    }

    @Test void rejectPartialAndMismatchedWrites() {
        assertEquals("receiver_mismatch",write(IADD,3,"a",false).reason());
        assertEquals("field_mismatch",write(IADD,2,"b",false).reason());
        assertEquals("nonlinear_or_unsupported",write(IADD,2,"a",true).reason());
        assertEquals("unsupported_arithmetic",write(IMUL,2,"a",false).reason());
    }

    @Test void missingAndUnknownAreNeverMatches() {
        var skip = View.skip("unsupported");
        var result = CounterBehavior.compare("s","b",21,0,
                Map.of("shared",skip,"left",skip),Map.of("shared",skip,"right",skip));
        assertEquals(Map.of("missing_source",1,"missing_binary",1,"both_unknown",1),result.counts());
        assertThrows(IllegalArgumentException.class,() -> CounterBehavior.compare("s","b",21,0,
                Map.of("a",skip),Map.of("b",skip)));
    }

    @Test void independentReadersAffectOnlyTheirOwnField() {
        String id = "Meter#run(LMeter;)V";
        var write = write(IADD,2,"a",false);
        var source = Map.of(id,write,"Meter#getOrders()I",new View(new Effect("Meter#a","int",-1,0,List.of()),null));
        var binary = Map.of(id,write,"Meter#getOrders()I",new View(new Effect("Meter#b","int",-1,0,List.of()),null));
        var result = CounterBehavior.compare("s","b",21,0,source,binary);
        assertEquals("different",result.rows().getFirst().status());
        assertEquals("match",result.rows().getLast().status());
        assertTrue(result.rows().getLast().cosine()<0.9);
    }
}
