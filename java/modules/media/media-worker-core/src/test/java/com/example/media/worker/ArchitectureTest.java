package com.example.media.worker;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The boundary guard of the shared worker core: it is plain Java on purpose, so the deployables own
 * every framework detail and the algorithm stays testable without a Spring context.
 */
@AnalyzeClasses(packages = "com.example.media.worker")
class ArchitectureTest {

    @ArchTest
    static final ArchRule coreIsFreeOfFrameworks = noClasses()
            .that().resideInAPackage("com.example.media.worker..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..",
                    "jakarta.persistence..",
                    "io.minio..",
                    "tools.jackson..",
                    "com.fasterxml.jackson..");

    @ArchTest
    static final ArchRule coreDoesNotDependOnTheDeployables = noClasses()
            .that().resideInAPackage("com.example.media.worker..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.example.media.registry..",
                    "com.example.media.api..",
                    "com.example.media.imageworker..",
                    "com.example.media.video_worker..");
}
