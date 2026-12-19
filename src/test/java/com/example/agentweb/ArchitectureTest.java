package com.example.agentweb;

import com.example.agentweb.app.runtime.architecturefixture.ProviderSdkLeak;
import com.example.agentweb.interfaces.architecturefixture.ProviderCliLeak;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DDD 分层护栏。Domain 零外层依赖，Application 零 Infrastructure 具体依赖。
 *
 * @author zhourui(V33215020)
 * @since 2026-07-04
 */
@AnalyzeClasses(packages = "com.example.agentweb", importOptions = ImportOption.DoNotIncludeTests.class)
public class ArchitectureTest {

    @ArchTest
    static final ArchRule A1_DOMAIN_ZERO_OUTWARD_DEPENDENCY = noClasses()
            .that().resideInAPackage("com.example.agentweb.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.example.agentweb.app..",
                    "com.example.agentweb.infra..",
                    "com.example.agentweb.interfaces..");

    @ArchTest
    static final ArchRule A2_APP_PORTS_CONSUMED_ONLY_BY_APP_AND_INFRA = classes()
            .that().resideInAPackage("com.example.agentweb.app..port..")
            .should().onlyBeAccessed().byAnyPackage(
                    "com.example.agentweb.app..",
                    "com.example.agentweb.infra..",
                    "com.example.agentweb.config..");

    @ArchTest
    static final ArchRule A3_PROVIDER_PACKAGE_BOUNDARY = noClasses()
            .that().resideInAnyPackage(
                    "com.example.agentweb.app..",
                    "com.example.agentweb.domain..",
                    "com.example.agentweb.interfaces..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.example.agentweb.config.nativeagent..",
                    "com.example.agentweb.infra.agentrun..",
                    "com.example.agentweb.infra.cli..",
                    "com.example.agentweb.infra.nativeagent..");

    @ArchTest
    static final ArchRule A4_APP_NOT_DEPEND_ON_INFRA = noClasses()
            .that().resideInAPackage("com.example.agentweb.app..")
            .should().dependOnClassesThat().resideInAPackage("com.example.agentweb.infra..");

    @ArchTest
    static final ArchRule A7_AGENTKIT_NOT_EXPOSED_TO_CORE_OR_INTERFACES = noClasses()
            .that().resideInAnyPackage(
                    "com.example.agentweb.app..",
                    "com.example.agentweb.domain..",
                    "com.example.agentweb.interfaces..")
            .should().dependOnClassesThat().resideInAPackage("com.anthropic.agentkit..");

    @ArchTest
    static final ArchRule A8_AGENTKIT_DEPENDENCIES_CONFINED_TO_NATIVE_ADAPTER = noClasses()
            .that().resideOutsideOfPackages(
                    "com.example.agentweb.config.nativeagent..",
                    "com.example.agentweb.infra.nativeagent..")
            .should().dependOnClassesThat().resideInAPackage("com.anthropic.agentkit..");

    @Test
    void providerRulesShouldRejectCliAdapterAndSdkLeaks() {
        assertRejects(A3_PROVIDER_PACKAGE_BOUNDARY, ProviderCliLeak.class);
        assertRejects(A7_AGENTKIT_NOT_EXPOSED_TO_CORE_OR_INTERFACES,
                ProviderSdkLeak.class);
    }

    @Test
    void springProxiedClassesShouldNotBeFinal() {
        JavaClasses mainClasses = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.example.agentweb");
        List<String> violations = new ArrayList<String>();
        for (JavaClass javaClass : mainClasses) {
            boolean transactional = javaClass.isAnnotatedWith(
                    Transactional.class)
                    || javaClass.getMethods().stream().anyMatch(method ->
                    method.isAnnotatedWith(Transactional.class));
            boolean repository = javaClass.isAnnotatedWith(Repository.class);
            if ((transactional || repository)
                    && javaClass.getModifiers().contains(JavaModifier.FINAL)) {
                violations.add(javaClass.getName());
            }
        }
        assertFalse(violations.size() > 0,
                () -> "Spring proxied classes must not be final: " + violations);
    }

    @Test
    void applicationAndInfrastructureRootPackagesShouldStayEmpty() {
        JavaClasses mainClasses = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.example.agentweb");
        List<String> flatClasses = new ArrayList<String>();
        for (JavaClass javaClass : mainClasses) {
            String packageName = javaClass.getPackageName();
            if ("com.example.agentweb.app".equals(packageName)
                    || "com.example.agentweb.infra".equals(packageName)) {
                flatClasses.add(javaClass.getName());
            }
        }
        assertTrue(flatClasses.isEmpty(),
                () -> "Layer root packages must not contain concrete classes: " + flatClasses);
    }

    private static void assertRejects(ArchRule rule, Class<?> violatingClass) {
        JavaClasses fixture = new ClassFileImporter().importClasses(violatingClass);
        EvaluationResult result = rule.evaluate(fixture);
        assertTrue(result.hasViolation(),
                () -> rule.getDescription() + " should reject " + violatingClass.getName());
        assertTrue(result.getFailureReport().toString().contains(violatingClass.getName()),
                () -> result.getFailureReport().toString());
    }
}
