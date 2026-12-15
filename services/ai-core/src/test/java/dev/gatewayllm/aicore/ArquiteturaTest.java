package dev.gatewayllm.aicore;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.base.DescribedPredicate.alwaysTrue;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.library.Architectures.onionArchitecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Arquitetura hexagonal do ai-core. O domínio e a aplicação são Java puro: sem Spring (Spring
 * Security incluído), sem Jakarta, sem Spring AI, sem Reactor e sem OpenTelemetry (ADR-0009).
 * Adapters dependem do núcleo, nunca o contrário, e não dependem uns dos outros.
 */
@AnalyzeClasses(packages = "dev.gatewayllm.aicore", importOptions = ImportOption.DoNotIncludeTests.class)
class ArquiteturaTest {

    @ArchTest
    static final ArchRule nucleoSoDependeDeJavaEDeSiMesmo = classes()
            .that().resideInAnyPackage("..aicore.domain..", "..aicore.application..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage("java..", "..aicore.domain..", "..aicore.application..")
            .as("domínio e aplicação só dependem de java.* e do próprio núcleo");

    @ArchTest
    static final ArchRule dependenciasApontamParaDentro = onionArchitecture()
            .domainModels("..aicore.domain..")
            .applicationServices("..aicore.application..")
            .adapter("web", "..aicore.adapter.in.web..")
            .adapter("litellm", "..aicore.adapter.out.litellm..")
            .adapter("pgvector", "..aicore.adapter.out.pgvector..")
            .adapter("texto", "..aicore.adapter.out.texto..")
            // config é a composição: monta adapters e núcleo, e nada depende dela.
            .ignoreDependency(resideInAPackage("..aicore.config.."), alwaysTrue())
            .withOptionalLayers(true);

    @ArchTest
    static final ArchRule nadaDependeDaComposicao = classes()
            .that().resideOutsideOfPackage("..aicore.config..")
            .should().onlyDependOnClassesThat().resideOutsideOfPackage("..aicore.config..")
            .as("só o pacote config monta as peças; nada depende dele");
}
