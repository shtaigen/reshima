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
 *
 * <p>Strings for numbers (ADR-005): by default Jackson reads a JSON string into a number
 * ({@code {"quantity":"1.5"}} → 1.5) and an empty or blank string as null (which would then take the
 * default). Coercion from string, empty string and boolean into integer and floating-point types
 * ({@code BigDecimal} is {@link LogicalType#Float}) fails here. A boolean already fails for the JDK number
 * deserializers of Jackson 3.1.8; it is set anyway, as ADR-005 states. An integer token into a
 * floating-point type ({@code {"quantity":1}}) stays allowed.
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
                .withCoercionConfig(LogicalType.Integer, config -> config
                        .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfig(LogicalType.Float, config -> config
                        .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                // A numeric string ("0") is an unknown enum value, not an index (ADR-005).
                .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }
}
