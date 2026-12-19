package com.zhu.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Nacos 只读 Skill 仓库只挂 companion 与 RAG；echo 与 docs 不挂。
 * 同时确保没有顺手打开动态 Skill / skill_manage。
 */
class NacosSkillWiringTest {

    @Test
    void companionAndRagAttachNacosSkillProvider() throws Exception {
        String companion = readModuleSource("agent-products/agent-product-companion",
                "com", "zhu", "product", "companion", "binding", "CompanionResidentAgentBinding.java");
        String rag = readModuleSource("agent-products/agent-product-rag",
                "com", "zhu", "product", "rag", "RagProductModule.java");

        assertThat(companion)
                .as("companion 须装配 Nacos Skill")
                .contains("NacosSkillRepositoryProvider")
                .contains("nacosSkills.attach(builder)")
                .contains("SKILL_USAGE_HINT");
        assertThat(rag)
                .as("RAG 须装配 Nacos Skill")
                .contains("NacosSkillRepositoryProvider")
                .contains("nacosSkills.attach(builder)")
                .contains("SKILL_USAGE_HINT");
    }

    @Test
    void echoAndDocsDoNotAttachNacosSkillsAndDynamicSkillsStayOff() throws Exception {
        String factory = readModuleSource("agent-core/agent-runtime",
                "com", "zhu", "runtime", "infrastructure", "agent", "HarnessAgentFactory.java");
        String docs = readModuleSource("agent-products/agent-product-docs",
                "com", "zhu", "product", "docs", "DocsProductModule.java");
        int echoStart = factory.indexOf("public void customizeEcho");
        assertThat(echoStart).isGreaterThanOrEqualTo(0);
        int echoEnd = factory.indexOf("private int maxIterations", echoStart);
        assertThat(echoEnd).isGreaterThan(echoStart);
        String echo = factory.substring(echoStart, echoEnd);

        assertThat(echo)
                .doesNotContain("NacosSkillRepositoryProvider")
                .doesNotContain("skillRepository(");
        assertThat(docs)
                .doesNotContain("NacosSkillRepositoryProvider")
                .doesNotContain("skillRepository(");
        assertThat(factory)
                .as("动态 Skill 继续关闭")
                .contains("disableDynamicSkills()");
    }

    @Test
    void onlyCompanionMergesNacosMcpServers() throws Exception {
        String companion = readModuleSource("agent-products/agent-product-companion",
                "com", "zhu", "product", "companion", "binding", "CompanionResidentAgentBinding.java");
        String rag = readModuleSource("agent-products/agent-product-rag",
                "com", "zhu", "product", "rag", "RagProductModule.java");
        String factory = readModuleSource("agent-core/agent-runtime",
                "com", "zhu", "runtime", "infrastructure", "agent", "HarnessAgentFactory.java");
        String docs = readModuleSource("agent-products/agent-product-docs",
                "com", "zhu", "product", "docs", "DocsProductModule.java");

        assertThat(companion)
                .as("companion 须把手写 MCP 与 Nacos MCP 合并")
                .contains("NacosMcpRepositoryProvider")
                .contains("nacosMcp.mergeInto(mcpTools)");
        assertThat(rag).doesNotContain("NacosMcpRepositoryProvider");
        assertThat(factory).doesNotContain("NacosMcpRepositoryProvider");
        assertThat(docs).doesNotContain("NacosMcpRepositoryProvider");
    }

    private static String readModuleSource(String moduleRelative, String... parts) throws Exception {
        Path path = Path.of("../..").resolve(moduleRelative).resolve("src").resolve("main").resolve("java");
        for (String part : parts) {
            path = path.resolve(part);
        }
        path = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            path = Path.of(moduleRelative).resolve("src").resolve("main").resolve("java");
            for (String part : parts) {
                path = path.resolve(part);
            }
            path = path.toAbsolutePath().normalize();
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
