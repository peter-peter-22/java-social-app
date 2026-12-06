package com.example.social.client;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The boundary guard of the client (modules/social/AGENTS.md): it talks HTTP and never touches
 * the server internals — no social registry/API and no media server modules or object storage.
 */
@AnalyzeClasses(packages = "com.example.social.client")
class ArchitectureTest {

    @ArchTest
    static final ArchRule clientDoesNotDependOnServerInternals = noClasses()
            .that().resideInAPackage("com.example.social.client..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.example.social.registry..",
                    "com.example.social.api..",
                    "com.example.media.registry..",
                    "com.example.media.api..",
                    "com.example.media.imageworker..",
                    "com.example.object_storage..");
}
