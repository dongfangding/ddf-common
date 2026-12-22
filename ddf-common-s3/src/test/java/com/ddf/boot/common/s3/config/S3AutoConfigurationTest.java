package com.ddf.boot.common.s3.config;

import com.ddf.boot.common.s3.api.S3Api;
import com.ddf.boot.common.s3.helper.FileUploadHelper;
import com.ddf.boot.common.s3.helper.S3Helper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.multipart.MultipartFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link S3AutoConfiguration} 条件装配测试：验证非 Web 应用缺少 spring-web ({@link MultipartFile}) 时正常启动。
 */
class S3AutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(S3AutoConfiguration.class))
            .withPropertyValues(
                    "customizer.infra.s3.enable=true",
                    "customizer.infra.s3.endpoint=http://localhost:9000",
                    "customizer.infra.s3.access-key=minioadmin",
                    "customizer.infra.s3.secret-key=minioadmin",
                    "customizer.infra.s3.bucket-name=demo-bucket"
            );

    @Test
    @DisplayName("缺少 MultipartFile（未引入 spring-web）时应跳过 FileUploadHelper 且正常装配 S3Api 与 S3Helper")
    void shouldStartCleanlyWithoutSpringWebAndSkipFileUploadHelper() {
        contextRunner
                .withClassLoader(new FilteredClassLoader(MultipartFile.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(S3Api.class);
                    assertThat(context).hasSingleBean(S3Helper.class);
                    assertThat(context).doesNotHaveBean(FileUploadHelper.class);
                });
    }

    @Test
    @DisplayName("存在 MultipartFile 时应完整装配 S3Api、S3Helper 与 FileUploadHelper")
    void shouldRegisterFileUploadHelperWhenMultipartFileIsPresent() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(S3Api.class);
            assertThat(context).hasSingleBean(S3Helper.class);
            assertThat(context).hasSingleBean(FileUploadHelper.class);
        });
    }
}
