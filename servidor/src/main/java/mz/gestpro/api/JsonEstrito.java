package mz.gestpro.api;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

/** Os campos e os tipos do JSON são os do contrato: o resto recusa-se, porque ignorá-lo podia emitir outra coisa. O dinheiro vem em texto: um número já pode ter perdido cêntimos em quem o enviou. */
@Configuration
class JsonEstrito {
    @Bean
    JsonMapperBuilderCustomizer semConversoes() {
        return json -> json.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .withCoercionConfig(LogicalType.Textual, c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail).setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .withCoercionConfig(LogicalType.OtherScalar, c -> c.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail))
            .addModule(new SimpleModule().addDeserializer(Instant.class, new InstanteEmTexto()));
    }

    /** O do Jackson também aceita números, que nenhuma configuração lhe tira. */
    private static class InstanteEmTexto extends StdDeserializer<Instant> {
        InstanteEmTexto() {
            super(Instant.class);
        }

        @Override
        public Instant deserialize(JsonParser json, DeserializationContext contexto) {
            if (!json.hasToken(JsonToken.VALUE_STRING)) return (Instant) contexto.handleUnexpectedToken(Instant.class, json);
            try {
                return Instant.parse(json.getString());
            } catch (DateTimeParseException e) {
                return (Instant) contexto.handleWeirdStringValue(Instant.class, json.getString(), "não é um instante");
            }
        }
    }
}
