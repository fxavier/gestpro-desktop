package mz.gestpro.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.function.Function;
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
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

/** Os campos e os tipos do JSON são os do contrato: o resto recusa-se, porque ignorá-lo podia emitir outra coisa. O dinheiro vem em texto: um número já pode ter perdido cêntimos em quem o enviou. */
@Configuration
class JsonEstrito {
    @Bean
    JsonMapperBuilderCustomizer semConversoes() {
        return json -> json.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .withCoercionConfig(LogicalType.Textual, c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail).setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .withCoercionConfig(LogicalType.OtherScalar, c -> c.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail))
            .addModule(new SimpleModule().addDeserializer(Instant.class, new EmTexto<>(Instant.class, Instant::parse, "não é um instante"))
                .addDeserializer(LocalDate.class, new EmTexto<>(LocalDate.class, LocalDate::parse, "não é um dia")));
    }

    /** Os do Jackson também aceitam números e listas, que nenhuma configuração lhes tira. */
    private static class EmTexto<T> extends StdDeserializer<T> {
        private final Class<T> tipo;
        private final Function<String, T> ler;
        private final String erro;

        EmTexto(Class<T> tipo, Function<String, T> ler, String erro) {
            super(tipo);
            this.tipo = tipo;
            this.ler = ler;
            this.erro = erro;
        }

        @Override
        @SuppressWarnings("unchecked")
        public T deserialize(JsonParser json, DeserializationContext contexto) {
            if (!json.hasToken(JsonToken.VALUE_STRING)) return (T) contexto.handleUnexpectedToken(tipo, json);
            try {
                return ler.apply(json.getString());
            } catch (DateTimeParseException e) {
                return (T) contexto.handleWeirdStringValue(tipo, json.getString(), erro);
            }
        }
    }
}
