package com.example.agentweb.infra.capability;

import com.example.agentweb.domain.capability.CapabilityCatalogException;
import com.example.agentweb.domain.capability.CapabilityKind;
import com.example.agentweb.domain.capability.SkillPackage;
import com.example.agentweb.domain.capability.SkillTrustSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件系统 Skill Catalog Manifest、Package Hash、热发现和路径安全测试。
 *
 * @author alex
 * @since 2026-07-23
 */
class FileSystemSkillCatalogTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldParseSkillAndHashManifestEntryAndDeclaredResources() throws IOException {
        Path skillDir = writeSkill(tempDir, "java-review", "references/rules.md");
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(tempDir, SkillTrustSource.PLATFORM);

        SkillPackage first = catalog.discover().get(0);
        Files.write(skillDir.resolve("references/rules.md"), "changed rules".getBytes(StandardCharsets.UTF_8));
        SkillPackage second = catalog.discover().get(0);

        assertEquals("java-review", first.getManifest().getId());
        assertEquals(SkillTrustSource.PLATFORM, first.getManifest().getTrustSource());
        assertEquals(Collections.singleton("ANALYSIS"),
                first.getManifest().getApplicableUseCases());
        assertEquals(CapabilityKind.COMMAND,
                first.getManifest().getCapabilityRequests().get(0).getKind());
        assertEquals("# Java review", first.getEntryContent());
        assertEquals("rules", new String(first.getResourceContents()
                .get("references/rules.md"), StandardCharsets.UTF_8));
        assertNotEquals(first.getPackageHash(), second.getPackageHash());
    }

    @Test
    void shouldHotDiscoverNewPackageWithoutRestart() throws IOException {
        writeSkill(tempDir, "first", "references/rules.md");
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(tempDir, SkillTrustSource.PLATFORM);
        assertEquals(1, catalog.discover().size());

        writeSkill(tempDir, "second", "references/rules.md");

        assertEquals(2, catalog.discover().size());
    }

    @Test
    void should_DiscoverAllCodexSkills_When_RootContainsNestedSkillDirectories()
            throws IOException {
        // Given
        writeCodexSkill(tempDir.resolve("java-tdd"), "java-tdd",
                "Develop Java changes with TDD", "references/workflow.md");
        writeCodexSkill(tempDir.resolve(".system/imagegen"), "imagegen",
                "Generate and edit images", "references/safety.md");
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(
                tempDir, SkillTrustSource.APPROVED_USER);

        // When
        List<SkillPackage> skills = catalog.discover();

        // Then
        assertEquals(2, skills.size());
        SkillPackage javaTdd = findSkill(skills, "java-tdd");
        SkillPackage imageGeneration = findSkill(skills, "imagegen");
        assertTrue(javaTdd != null);
        assertTrue(imageGeneration != null);
        assertEquals("Develop Java changes with TDD",
                javaTdd.getManifest().getDescription());
        assertEquals(SkillTrustSource.APPROVED_USER,
                javaTdd.getManifest().getTrustSource());
        assertTrue(javaTdd.getManifest().getVersion()
                .matches("sha256-[A-Za-z0-9_-]{43}"));
        assertTrue(javaTdd.getEntryContent().startsWith("---\nname: java-tdd\n"));
        assertEquals("java-tdd resource", new String(javaTdd.getResourceContents()
                .get("references/workflow.md"), StandardCharsets.UTF_8));
    }

    @Test
    void should_PreserveCodexSkillDescription_When_DescriptionUsesSupportedMaximum()
            throws IOException {
        // Given
        String codexMaximumDescription = "x".repeat(1024);
        writeCodexSkill(tempDir.resolve("imagegen"), "imagegen",
                codexMaximumDescription, "references/safety.md");
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(
                tempDir, SkillTrustSource.PLATFORM);

        // When
        SkillPackage skill = catalog.discover().get(0);

        // Then
        assertEquals(codexMaximumDescription,
                skill.getManifest().getDescription());
    }

    @Test
    void should_DeriveNewVersion_When_CodexSkillContentChanges()
            throws IOException {
        // Given
        Path skillDirectory = tempDir.resolve("java-tdd");
        writeCodexSkill(skillDirectory, "java-tdd",
                "Develop Java changes with TDD", "references/workflow.md");
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(
                tempDir, SkillTrustSource.APPROVED_USER);
        SkillPackage first = catalog.discover().get(0);

        // When
        Files.writeString(skillDirectory.resolve("references/workflow.md"),
                "changed workflow");
        SkillPackage changed = catalog.discover().get(0);

        // Then
        assertNotEquals(first.getPackageHash(), changed.getPackageHash());
        assertNotEquals(first.getManifest().getVersion(),
                changed.getManifest().getVersion());
    }

    @Test
    void should_IgnoreUnsafeFiles_When_CodexSkillContainsNativeInstructionsAndLinks()
            throws IOException {
        // Given
        Path skillDirectory = tempDir.resolve("safe-skill");
        writeCodexSkill(skillDirectory, "safe-skill",
                "Use only package files", "references/rules.md");
        Files.writeString(skillDirectory.resolve("AGENTS.md"), "do not import");
        Path external = Files.writeString(tempDir.resolve("external.txt"), "secret");
        Files.createSymbolicLink(
                skillDirectory.resolve("references/external.txt"), external);
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(
                tempDir, SkillTrustSource.APPROVED_USER);

        // When
        SkillPackage skill = catalog.discover().get(0);

        // Then
        assertFalse(skill.getResourceHashes().containsKey("AGENTS.md"));
        assertFalse(skill.getResourceHashes().containsKey(
                "references/external.txt"));
        assertFalse(skill.getResourceContents().containsKey(
                "references/external.txt"));
    }

    @Test
    void shouldParsePublicApplicableUseCasesForStageDefinitions() throws IOException {
        Path skillDir = writeSkill(
                tempDir, "solution-design", "references/rules.md");
        replaceManifestDeclaration(
                skillDir, "applicableUseCases: [ANALYSIS]\n",
                "applicableUseCases: [SOLUTION_DESIGN]\n");

        SkillPackage skill = new FileSystemSkillCatalog(
                tempDir, SkillTrustSource.PLATFORM).discover().get(0);

        assertEquals(Collections.singleton("SOLUTION_DESIGN"),
                skill.getManifest().getApplicableUseCases());
        assertTrue(skill.getManifest().supports("SOLUTION_DESIGN", "CODEX"));
    }

    @Test
    void shouldRejectUnknownManifestField()
            throws IOException {
        Path skillDir = writeSkill(
                tempDir, "unsupported-field", "references/rules.md");
        replaceManifestDeclaration(
                skillDir, "applicableUseCases: [ANALYSIS]\n",
                "applicableUseCases: [ANALYSIS]\n"
                        + "unsupportedField: [ANALYSIS]\n");

        CapabilityCatalogException failure = assertThrows(
                CapabilityCatalogException.class,
                () -> new FileSystemSkillCatalog(
                        tempDir, SkillTrustSource.PLATFORM).discover());

        assertEquals("CATALOG_MANIFEST_INVALID", failure.getCode());
    }

    @Test
    void shouldRejectManifestMissingApplicableUseCases()
            throws IOException {
        Path skillDir = writeSkill(
                tempDir, "missing-use-cases", "references/rules.md");
        replaceManifestDeclaration(
                skillDir, "applicableUseCases: [ANALYSIS]\n", "");

        CapabilityCatalogException failure = assertThrows(
                CapabilityCatalogException.class,
                () -> new FileSystemSkillCatalog(
                        tempDir, SkillTrustSource.PLATFORM).discover());

        assertEquals("CATALOG_MANIFEST_INVALID", failure.getCode());
    }

    @Test
    void shouldNotReadOrHashCliNativeInstructionFiles() throws IOException {
        Path skillDir = writeSkill(tempDir, "java-review", "references/rules.md");
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(tempDir, SkillTrustSource.PLATFORM);
        SkillPackage first = catalog.discover().get(0);
        Files.write(skillDir.resolve("AGENTS.md"), "do not inject".getBytes(StandardCharsets.UTF_8));
        Files.write(skillDir.resolve("CLAUDE.md"), "do not inject".getBytes(StandardCharsets.UTF_8));

        SkillPackage second = catalog.discover().get(0);

        assertEquals(first.getPackageHash(), second.getPackageHash());
        assertFalse(second.getResourceHashes().containsKey("AGENTS.md"));
        assertFalse(second.getResourceHashes().containsKey("CLAUDE.md"));
    }

    @Test
    void shouldRejectResourcePathEscapeAndForgedTrustSource() throws IOException {
        writeSkill(tempDir, "escaping", "../outside.md");
        Files.write(tempDir.resolve("escaping/outside.md"), "outside".getBytes(StandardCharsets.UTF_8));

        CapabilityCatalogException pathError = assertThrows(CapabilityCatalogException.class,
                () -> new FileSystemSkillCatalog(tempDir, SkillTrustSource.PLATFORM).discover());
        assertEquals("CATALOG_PATH_ESCAPE", pathError.getCode());

        Path trustedRoot = Files.createDirectory(tempDir.resolve("trusted"));
        writeSkill(trustedRoot, "forged", "references/rules.md");
        Path manifest = trustedRoot.resolve("forged/1.0.0/manifest.yml");
        String content = new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8)
                .replace("trustSource: PLATFORM", "trustSource: WORKSPACE");
        Files.write(manifest, content.getBytes(StandardCharsets.UTF_8));

        CapabilityCatalogException trustError = assertThrows(CapabilityCatalogException.class,
                () -> new FileSystemSkillCatalog(trustedRoot, SkillTrustSource.PLATFORM).discover());
        assertEquals("CATALOG_TRUST_SOURCE_MISMATCH", trustError.getCode());
    }

    @Test
    void shouldDeclareCodexAsTheRuntimeForCodexStyleSkills() throws IOException {
        // Given: 用户级 SKILL.md 包是运行时无关的提示词捆绑，交付由各方言 writer 落地
        writeCodexSkill(tempDir, "fast-test",
                "快速运行 Java 单元测试", "references/usage.md");

        SkillPackage skill = new FileSystemSkillCatalog(
                tempDir, SkillTrustSource.APPROVED_USER).discover().get(0);

        // Then: SKILL.md 样式技能包支持 Codex 与 Antigravity 执行。
        assertEquals(Set.of("CODEX", "ANTIGRAVITY"), skill.getManifest().getCompatibleRuntimes());
        assertTrue(skill.getManifest().getCompatibleRuntimes().contains("CODEX"));
        assertTrue(skill.getManifest().getCompatibleRuntimes().contains("ANTIGRAVITY"));
    }

    @Test
    void should_DiscoverCodexSkills_When_SkillDirectoryIsSymbolicLink() throws IOException {
        // Given: 管理员配置根下的 skill 目录以符号链接组织(如 ~/.agents/skills/<name> → 真实目录)
        Path realSkill = tempDir.resolve("real-skills/java-tdd");
        writeCodexSkill(realSkill, "java-tdd",
                "Develop Java changes with TDD", "references/workflow.md");
        Path configuredRoot = tempDir.resolve("configured-root");
        Files.createDirectories(configuredRoot);
        Files.createSymbolicLink(configuredRoot.resolve("java-tdd"),
                realSkill.toAbsolutePath());
        FileSystemSkillCatalog catalog = new FileSystemSkillCatalog(
                configuredRoot, SkillTrustSource.APPROVED_USER);

        // When
        List<SkillPackage> skills = catalog.discover();

        // Then
        assertEquals(1, skills.size());
        assertEquals("java-tdd", skills.get(0).getManifest().getId());
        assertEquals("Develop Java changes with TDD",
                skills.get(0).getManifest().getDescription());
        assertEquals("java-tdd resource", new String(skills.get(0).getResourceContents()
                .get("references/workflow.md"), StandardCharsets.UTF_8));
    }

    private Path writeSkill(Path root, String id, String resource) throws IOException {
        Path skillDir = Files.createDirectories(root.resolve(id).resolve("1.0.0"));
        Files.createDirectories(skillDir.resolve("references"));
        Files.write(skillDir.resolve("manifest.yml"), manifest(id, resource).getBytes(StandardCharsets.UTF_8));
        Files.write(skillDir.resolve("SKILL.md"), ("# " + displayName(id)).getBytes(StandardCharsets.UTF_8));
        if (!resource.startsWith("..")) {
            Path declared = skillDir.resolve(resource);
            Files.createDirectories(declared.getParent());
            Files.write(declared, "rules".getBytes(StandardCharsets.UTF_8));
        }
        return skillDir;
    }

    private void writeCodexSkill(
            Path skillDirectory, String name, String description, String resource)
            throws IOException {
        Files.createDirectories(skillDirectory.resolve("references"));
        Files.writeString(skillDirectory.resolve("SKILL.md"), "---\n"
                + "name: " + name + "\n"
                + "description: " + description + "\n"
                + "---\n\n# " + name + "\n");
        Files.writeString(skillDirectory.resolve(resource), name + " resource");
    }

    private void replaceManifestDeclaration(
            Path skillDir, String declaration, String replacement)
            throws IOException {
        Path manifestPath = skillDir.resolve("manifest.yml");
        String manifest = new String(
                Files.readAllBytes(manifestPath), StandardCharsets.UTF_8);
        Files.write(manifestPath,
                manifest.replace(declaration, replacement)
                        .getBytes(StandardCharsets.UTF_8));
    }

    private SkillPackage findSkill(List<SkillPackage> packages, String id) {
        for (SkillPackage skillPackage : packages) {
            if (id.equals(skillPackage.getManifest().getId())) {
                return skillPackage;
            }
        }
        return null;
    }

    private String manifest(String id, String resource) {
        return "schemaVersion: '1'\n"
                + "id: " + id + "\n"
                + "version: 1.0.0\n"
                + "description: " + id + " description\n"
                + "applicableUseCases: [ANALYSIS]\n"
                + "techTags: [java]\n"
                + "explicitTriggers: [review]\n"
                + "entry: SKILL.md\n"
                + "resources: [" + resource + "]\n"
                + "dependencies: []\n"
                + "conflicts: []\n"
                + "runtimes: [CODEX]\n"
                + "trustSource: PLATFORM\n"
                + "capabilities:\n"
                + "  - kind: COMMAND\n"
                + "    access: EXECUTE\n"
                + "    resource: mvn-test\n";
    }

    private String displayName(String id) {
        if ("java-review".equals(id)) {
            return "Java review";
        }
        return id;
    }
}
