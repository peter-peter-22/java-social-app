package com.example.media.videoworker;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The boundary guard of the worker (modules/media/AGENTS.md): the worker transforms files and moves
 * them through object storage; it cannot import the registry adapter or the API.
 */
@AnalyzeClasses(packages = "com.example.media.videoworker")
class ArchitectureTest {

    @ArchTest
    static final ArchRule workerDoesNotDependOnTheServer = noClasses()
            .that().resideInAPackage("com.example.media.videoworker..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.example.media.registry..",
                    "com.example.media.api..");
}
