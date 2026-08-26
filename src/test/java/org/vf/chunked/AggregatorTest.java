package org.vf.chunked;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AggregatorTest {

    @TempDir
    Path repo;

    @Test
    void javaModeCollectsAllJavaFiles() throws Exception {
        Files.createDirectories(repo.resolve("src/main/java/com/example"));
        Files.writeString(repo.resolve("src/main/java/com/example/A.java"), "a");
        Files.writeString(repo.resolve("src/main/java/com/example/B.java"), "b");
        Files.writeString(repo.resolve("README.md"), "readme");
        Files.writeString(repo.resolve("src/main/java/com/example/LoginWebTest.java"), "webtest");

        List<SourceFile> files = Aggregator.aggregate(repo, Mode.JAVA);
        assertEquals(3, files.size());
        assertTrue(files.stream().anyMatch(f -> f.path().endsWith("A.java")));
        assertTrue(files.stream().anyMatch(f -> f.path().endsWith("LoginWebTest.java")));
    }

    @Test
    void webtestsModeCollectsOnlyWebTestFiles() throws Exception {
        Files.writeString(repo.resolve("LoginWebTest.java"), "webtest");
        Files.writeString(repo.resolve("CheckoutWebTest.java"), "webtest");
        Files.writeString(repo.resolve("Service.java"), "java");

        List<SourceFile> files = Aggregator.aggregate(repo, Mode.WEBTESTS);
        assertEquals(2, files.size());
        assertTrue(files.stream().allMatch(f -> f.path().endsWith("WebTest.java")));
    }

    @Test
    void skipsGitDirectory() throws Exception {
        Files.createDirectories(repo.resolve(".git"));
        Files.writeString(repo.resolve(".git/config"), "x");
        Files.writeString(repo.resolve("A.java"), "a");

        List<SourceFile> files = Aggregator.aggregate(repo, Mode.JAVA);
        assertEquals(1, files.size());
    }

    @Test
    void emptyRepoReturnsEmptyList() throws Exception {
        assertTrue(Aggregator.aggregate(repo, Mode.JAVA).isEmpty());
        assertTrue(Aggregator.aggregate(repo, Mode.WEBTESTS).isEmpty());
    }
}
