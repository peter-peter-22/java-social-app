package com.example.social.contract;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The boundary guard of the contract (modules/social/AGENTS.md): the domain vocabulary is plain
 * Java and cannot import Spring, JPA, Minio, or Jackson, and nothing in it may point at a server
 * module — neither the social registry/API nor any media server module.
 */
@AnalyzeClasses(packages = "com.example.social.contract")
class ArchitectureTest {

    @ArchTest
    static final ArchRule contractIsFreeOfFrameworks = noClasses()
            .that().resideInAPackage("com.example.social.contract..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..",
                    "jakarta.persistence..",
                    "io.minio..",
                    "tools.jackson..",
                    "com.fasterxml.jackson..");

    @ArchTest
    static final ArchRule contractDoesNotDependOnServerModules = noClasses()
            .that().resideInAPackage("com.example.social.contract..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.example.social.registry..",
                    "com.example.social.api..",
                    "com.example.social.client..",
                    "com.example.media.registry..",
                    "com.example.media.api..",
                    "com.example.media.imageworker..",
                    "com.example.object_storage..");
}
