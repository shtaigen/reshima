package io.github.shtaigen.reshima.common.json;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.type.LogicalType;

/**
 * Wrong JSON types are 400 (ADR-005). By default Jackson 3 reads a number or boolean into a {@code String}
 * as its text ({@code {"name":123}} → "123"), an integer into an enum as its index ({@code {"role":0}} →
 * the first constant) and a numeric string into an enum as its index ({@code {"role":"0"}}). Here those
 * coercions fail, so the request body is unreadable → 400 without {@code errors}. Enums accept only their
 * constant names. Applies to every request body.
 */
@Configuration(proxyBeanMethods = false)
class StrictJsonTypesConfig {

    @Bean
    JsonMapperBuilderCustomizer strictJsonTypes() {
        return builder -> builder
                .withCoercionConfig(LogicalType.Textual, config -> config
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfig(LogicalType.Enum, config -> config
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                // A numeric string ("0") is an unknown enum value, not an index (ADR-005).
                .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }
}
