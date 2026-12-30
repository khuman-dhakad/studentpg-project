package com.studentpg.testing;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;

import com.studentpg.modules.publicapi.controller.PublicPGController;
import com.studentpg.modules.student.service.StudentService;
import com.studentpg.security.jwt.JwtService;
import com.studentpg.security.userdetails.CustomUserDetailsService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@WebMvcTest(PublicPGController.class)
@ActiveProfiles("test")
class TestMongoSafetyGuardTest {

    @Autowired
    private Environment environment;

    @MockBean
    private StudentService studentService;

    @MockBean
    private JwtService jwtService;

    @MockBean
    private CustomUserDetailsService customUserDetailsService;

    @MockBean
    private com.studentpg.security.csrf.CsrfTokenService csrfTokenService;

    @MockBean
    private com.studentpg.security.util.ClientIpResolver clientIpResolver;

    @Test
    @DisplayName("Active Spring test context resolves strictly to local loopback MongoDB URI")
    void testContextUsesOnlyLoopbackMongoUri() {
        String resolvedUri = environment.getProperty("spring.data.mongodb.uri");
        assertThat(resolvedUri).isEqualTo("mongodb://127.0.0.1:27017/studentpg_test");
        TestMongoSafetyEnvironmentPostProcessor.assertSafeTestMongoUri(resolvedUri);

        String envMongoUri = environment.getProperty("MONGO_URI");
        assertThat(envMongoUri).doesNotContain("mongodb+srv", "mongodb.net");
    }

    @Test
    @DisplayName("Guard accepts loopback URIs and rejects Atlas SRV or remote hosts without leaking credentials")
    void guardBlocksLiveAndRemoteMongoUris() {
        TestMongoSafetyEnvironmentPostProcessor.assertSafeTestMongoUri("mongodb://localhost:27017/studentpg_ci");
        TestMongoSafetyEnvironmentPostProcessor.assertSafeTestMongoUri("mongodb://127.0.0.1:27017/studentpg_test");
        TestMongoSafetyEnvironmentPostProcessor.assertSafeTestMongoUri("mongodb://[::1]:27017/studentpg_test");

        assertThatThrownBy(() -> TestMongoSafetyEnvironmentPostProcessor.assertSafeTestMongoUri(
                "mongodb+srv://produser:supersecret@cluster0.abcd12.mongodb.net/studentpg_prod"
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Blocked attempt")
                .hasMessageNotContaining("supersecret");

        assertThatThrownBy(() -> TestMongoSafetyEnvironmentPostProcessor.assertSafeTestMongoUri(
                "mongodb://user:pass@192.168.10.50:27017/prod"
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("non-loopback MongoDB host")
                .hasMessageNotContaining("pass");

        TestMongoSafetyEnvironmentPostProcessor processor = new TestMongoSafetyEnvironmentPostProcessor();
        MockEnvironment atlasEnv = new MockEnvironment()
                .withProperty("spring.data.mongodb.uri", "mongodb+srv://u:p@cluster0.xyz.mongodb.net/live");
        assertThatThrownBy(() -> processor.postProcessEnvironment(atlasEnv, new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Blocked attempt");
    }
}
