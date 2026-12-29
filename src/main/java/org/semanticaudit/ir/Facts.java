package org.semanticaudit.ir;

import java.security.*;
import java.util.*;

public final class Facts {
    private Facts() {}
    public static final int VERSION = 8;

    public static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    public record Span(long start, long end, long line, long column) {}
    public record Type(String name, String kind, List<String> annotations, Span span) {}
    public record Parameter(String name, String type, List<String> annotations) {}
    public record Method(String id, String owner, String name, List<Parameter> parameters,
                         String returns, List<String> annotations, String doc,
                         Span span, Span body, Integer delegateSlot, boolean forwarding, Flow flow, Mutation mutation,
                         String returnedField) {}
    public record Mutation(int slot, String field, int delta, String fieldId, String fieldType) {}
    public record Flow(int entry, List<Node> nodes) {}
    public enum Kind { EXIT, RETURN, THROW, BRANCH, BIND, CALL, BACK_EDGE, GAP }
    public record Node(Kind kind, Span span, String value, List<String> operands, int next, int otherwise) {}
    public record Call(String caller, String select, String target, String resolution,
                       List<Span> arguments, Span span) {}
    public record Problem(String code, long line, long column) {}
    public record Unit(String path, String sha256, String packageName, List<Type> types,
                       List<Method> methods, List<Call> calls, List<Problem> problems) {
        public Unit {
            types = List.copyOf(types);
            methods = List.copyOf(methods);
            calls = List.copyOf(calls);
            problems = List.copyOf(problems);
        }
    }
}
