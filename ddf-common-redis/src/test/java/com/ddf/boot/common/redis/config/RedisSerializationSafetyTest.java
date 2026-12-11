package com.ddf.boot.common.redis.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link RedisCustomizeAutoConfiguration#buildSafeObjectMapper()} 多态类型白名单安全测试。
 * <p>验证开启默认 typing 后，仅白名单内（java.lang. / java.util. / java.time. / java.math. /
 * com.ddf.boot.）的类型可反序列化，白名单外类型（潜在反序列化 RCE 载体）被拒绝。</p>
 *
 * @author snowball
 */
class RedisSerializationSafetyTest {

    private ObjectMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        // buildSafeObjectMapper 为 private static，通过反射获取
        Method method = RedisCustomizeAutoConfiguration.class.getDeclaredMethod("buildSafeObjectMapper");
        method.setAccessible(true);
        mapper = (ObjectMapper) method.invoke(null);
    }

    @Test
    @DisplayName("白名单内 java.util.ArrayList 可正常序列化与反序列化")
    void shouldAllowJavaUtilArrayList() throws JsonProcessingException {
        List<String> source = new ArrayList<>(List.of("a", "b"));

        String json = mapper.writeValueAsString(source);
        Object result = mapper.readValue(json, Object.class);

        assertThat(result).isInstanceOf(ArrayList.class);
        assertThat((List<Object>) result).containsExactly("a", "b");
    }

    @Test
    @DisplayName("白名单内 com.ddf.boot.* 类型可正常序列化与反序列化")
    void shouldAllowComDdfBootType() throws JsonProcessingException {
        SafeDto source = new SafeDto("hello", 42);

        String json = mapper.writeValueAsString(source);
        Object result = mapper.readValue(json, Object.class);

        assertThat(result).isInstanceOf(SafeDto.class);
        assertThat(((SafeDto) result).getName()).isEqualTo("hello");
        assertThat(((SafeDto) result).getAge()).isEqualTo(42);
    }

    @Test
    @DisplayName("白名单外类型 com.example.Malicious 被拒绝")
    void shouldRejectNonWhitelistedType() {
        String maliciousJson = "{\"@class\":\"com.example.Malicious\",\"value\":\"x\"}";

        assertThatThrownBy(() -> mapper.readValue(maliciousJson, Object.class)).isInstanceOf(
                JsonProcessingException.class);
    }

    @Test
    @DisplayName("白名单外真实存在的类型也被拒绝")
    void shouldRejectExistingNonWhitelistedType() {
        String maliciousJson = "{\"@class\":\"org.springframework.core.io.ClassPathResource\",\"path\":\"x\"}";

        assertThatThrownBy(() -> mapper.readValue(maliciousJson, Object.class)).isInstanceOf(
                JsonProcessingException.class);
    }

    /**
     * 位于 com.ddf.boot.* 前缀下的测试 DTO，用于验证白名单前缀匹配。
     */
    public static class SafeDto {

        private String name;
        private int age;

        public SafeDto() {
        }

        public SafeDto(String name, int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getAge() {
            return age;
        }

        public void setAge(int age) {
            this.age = age;
        }
    }
}
