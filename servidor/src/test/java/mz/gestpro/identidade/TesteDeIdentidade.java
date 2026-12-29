package mz.gestpro.identidade;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import mz.gestpro.TesteDoServidor;
import org.springframework.context.annotation.Import;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@TesteDoServidor
@Import(ApoioDeIdentidade.class)
@interface TesteDeIdentidade {}
