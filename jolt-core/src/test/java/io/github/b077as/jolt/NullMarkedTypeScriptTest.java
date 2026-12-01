package io.github.b077as.jolt;

import io.github.b077as.jolt.nullmarked.FromMarkedPackage;
import io.github.b077as.jolt.nullmarked.NullMarked;
import io.github.b077as.jolt.nullmarked.NullUnmarked;
import io.github.b077as.jolt.nullmarked.Nullable;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code Rpc.typeScript} and null-marking: {@code @NullMarked} (on a record, a class around it or a package) makes components
 * required without annotating each one, {@code @Nullable} keeps one optional, the closest marker wins. The annotations are
 * stand-ins named like JSpecify's, because Jolt matches by simple name.
 */
class NullMarkedTypeScriptTest {

    @NullMarked
    record OnTheRecord(String name, @Nullable String nick, List<String> tags, Optional<String> due, int age) {}

    record Unmarked(String name) {}

    @NullMarked
    static class Holder {
        record Inside(String name, @Nullable Integer score) {}

        @NullUnmarked
        record OptedOut(String name) {}
    }

    @JoltRpc("marks")
    static class Api {
        @JoltRpc
        OnTheRecord onTheRecord() {
            return null;
        }

        @JoltRpc
        Unmarked unmarked() {
            return null;
        }

        @JoltRpc
        Holder.Inside inside() {
            return null;
        }

        @JoltRpc
        Holder.OptedOut optedOut() {
            return null;
        }

        @JoltRpc
        FromMarkedPackage fromPackage() {
            return null;
        }
    }

    private static String ts() {
        return Rpc.create().register(new Api()).typeScript();
    }

    @Test
    void aMarkedRecordNeedsNoAnnotationOnEveryComponent() {
        String ts = ts();
        assertTrue(ts.contains("export interface OnTheRecord {\n"
                + "  name: string;\n"
                + "  nick?: string | null;\n"
                + "  tags: string[];\n"
                + "  due?: string | null;\n" // an Optional can be empty, whatever the marking says
                + "  age: number;\n"
                + "}\n"), ts);
    }

    @Test
    void withoutAnyMarkerNothingChanges() {
        assertTrue(ts().contains("export interface Unmarked {\n  name?: string | null;\n}\n"), ts());
    }

    @Test
    void aClassAroundTheRecordMarksItAndTheClosestMarkerWins() {
        String ts = ts();
        assertTrue(ts.contains("export interface Inside {\n  name: string;\n  score?: number | null;\n}\n"), ts);
        assertTrue(ts.contains("export interface OptedOut {\n  name?: string | null;\n}\n"), "@NullUnmarked on the record beats @NullMarked on the class: " + ts);
    }

    @Test
    void aMarkedPackageMarksItsRecords() {
        assertTrue(ts().contains("export interface FromMarkedPackage {\n  name: string;\n  nick?: string | null;\n  age: number;\n}\n"), ts());
    }

    /** Like JSpecify's, which can only sit on a type. The stand-in used elsewhere may sit on a component too. */
    static class TypeOnly {
        @Retention(RetentionPolicy.RUNTIME)
        @Target(ElementType.TYPE_USE)
        @interface Nullable {}
    }

    @NullMarked
    record Inner(List<@Nullable String> tags, Map<String, @Nullable Integer> scores, @Nullable List<@Nullable String> both,
                 String @TypeOnly.Nullable [] maybeArray, @TypeOnly.Nullable String[] holes, List<List<@Nullable String>> deep) {}

    record Page<T>(List<T> items) {}

    @JoltRpc("inner")
    static class Signatures {
        @JoltRpc
        Inner record() {
            return null;
        }

        @JoltRpc
        @Nullable String maybe() {
            return null;
        }

        @JoltRpc
        List<@Nullable Unmarked> some() {
            return null;
        }

        @JoltRpc
        CompletionStage<@Nullable Unmarked> later() {
            return null;
        }

        @JoltRpc
        Page<@Nullable String> page() {
            return null;
        }

        @JoltRpc
        Flow.Publisher<@Nullable String> stream() {
            return null;
        }

        @JoltRpc
        void save(@Nullable Unmarked value) {
        }

        @JoltRpc
        void saveAll(List<@Nullable String> values) {
        }

        @JoltRpc
        List<String> plain(Unmarked value) {
            return null;
        }
    }

    @Test
    void nullableIsFollowedInsideTypes() {
        String ts = Rpc.create().register(new Signatures()).typeScript();
        assertTrue(ts.contains("export interface Inner {\n"
                + "  tags: (string | null)[];\n"
                + "  scores: Record<string, number | null>;\n"
                + "  both?: (string | null)[] | null;\n"
                + "  maybeArray?: string[] | null;\n"
                + "  holes: (string | null)[];\n"
                + "  deep: (string | null)[][];\n"
                + "}\n"), ts);
    }

    @Test
    void nullableIsFollowedOnWhatAMethodTakesAndReturns() {
        String ts = Rpc.create().register(new Signatures()).typeScript();
        for (String line : List.of(
                "\"inner.maybe\": { params: void; result: string | null };",
                "\"inner.some\": { params: void; result: (Unmarked | null)[] };",
                "\"inner.later\": { params: void; result: Unmarked | null };",
                "\"inner.page\": { params: void; result: Page<string | null> };",
                "\"inner.stream\": { params: void; item: string | null };",
                "\"inner.save\": { params: Unmarked | null; result: void };",
                "\"inner.saveAll\": { params: (string | null)[]; result: void };",
                "\"inner.plain\": { params: Unmarked; result: string[] };")) {
            assertTrue(ts.contains(line), line + " in " + ts);
        }
    }
}
