package com.mian02.campus;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 分层架构约束（把方案第三节的「分层铁律」固化成测试）：
 * 1. controller 不得直接依赖 mapper（必须经过 service）
 * 2. service 不得反向依赖 controller
 * 3. common 最底层，不得依赖 infra / 业务模块
 * 4. infra 基础设施不得依赖业务模块（通过 SPI/接口由业务实现）
 */
@AnalyzeClasses(packages = "com.mian02.campus", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule controllers_must_not_access_mappers = noClasses()
            .that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAPackage("..mapper..");

    @ArchTest
    static final ArchRule services_must_not_depend_on_controllers = noClasses()
            .that().resideInAPackage("..service..")
            .should().dependOnClassesThat().resideInAPackage("..controller..");

    @ArchTest
    static final ArchRule common_stays_independent = noClasses()
            .that().resideInAPackage("com.mian02.campus.common..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("com.mian02.campus.infra..", "com.mian02.campus.module..");

    @ArchTest
    static final ArchRule infra_must_not_depend_on_business_modules = noClasses()
            .that().resideInAPackage("com.mian02.campus.infra..")
            .should().dependOnClassesThat().resideInAPackage("com.mian02.campus.module..");
}
