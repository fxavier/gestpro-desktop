package mz.gestpro.api;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.MoradaDoServidor;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.identidade.Postos;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/postos")
class OperacoesDePostos {
    /** O segredo de um Posto novo segue aqui e nunca no corpo: a ligação nativa guarda-o e não o mostra à interface. */
    static final String SEGREDO_NOVO = "X-GestPro-Posto-Novo";

    record PedidoDeEmparelhamento(@NotBlank(message = "É obrigatório.") @Size(max = 40, message = "É demasiado comprido.") String codigo,
        @NotBlank(message = "É obrigatório.") @Pattern(regexp = "[^\\p{Cc}\\p{Cs}]{1,60}", message = "No máximo 60 caracteres.") String nome) {}

    record Posto(UUID id, String nome, Instant emparelhadoEm, Instant ultimoUsoEm, boolean activo, boolean esteProprio) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ListaDePostos(List<Posto> itens, Integer limite) {}

    record Convite(String codigo, Instant expiraEm, String impressaoDigital, List<String> enderecos) {}

    private final Postos postos;
    private final MoradaDoServidor morada;

    OperacoesDePostos(Postos postos, MoradaDoServidor morada) {
        this.postos = postos;
        this.morada = morada;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "core_tenancy:ver")
    ListaDePostos listarPostos(@RequestAttribute(PontoUnico.POSTO) UUID este) {
        var limite = postos.limite();
        return new ListaDePostos(postos.listar().stream().map(p -> paraFora(p, este)).toList(), limite.isPresent() ? limite.getAsInt() : null);
    }

    @PostMapping("/codigos")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar")
    Convite gerarCodigoDeEmparelhamento(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor) {
        var emitido = postos.gerarCodigo(autor.id());
        return new Convite(emitido.codigo(), emitido.expiraEm(), morada.impressaoDigital(), morada.enderecos());
    }

    @PostMapping
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, publica = true, semPosto = true)
    ResponseEntity<Posto> emparelharPosto(@Valid @RequestBody PedidoDeEmparelhamento p) {
        var novo = postos.emparelhar(p.codigo(), p.nome());
        return ResponseEntity.status(HttpStatus.CREATED).header(SEGREDO_NOVO, novo.segredo()).body(paraFora(novo.posto(), novo.posto().id()));
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar")
    void desactivarPosto(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        postos.desactivar(autor.posto(), autor.id(), id);
    }

    private static Posto paraFora(Postos.Posto p, UUID este) {
        return new Posto(p.id(), p.nome(), p.emparelhadoEm(), p.ultimoUsoEm(), p.activo(), p.id().equals(este));
    }
}
