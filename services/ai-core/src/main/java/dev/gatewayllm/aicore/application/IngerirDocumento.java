package dev.gatewayllm.aicore.application;

import dev.gatewayllm.aicore.domain.GrupoForaDoAlcanceException;
import dev.gatewayllm.aicore.domain.MascaradorDePii;
import dev.gatewayllm.aicore.domain.Solicitante;
import dev.gatewayllm.aicore.domain.TrechoDeDocumento;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Caso de uso da ingestão (§5.1): recusa grupo fora do alcance do perfil (ADR-0011), extrai o texto
 * do arquivo e recusa arquivo sem texto, mascara o texto inteiro e o título, que pode ser o nome do arquivo (ADR-0015), divide em trechos e os grava com os
 * metadados e o {@code sub} do autor.
 */
public final class IngerirDocumento {

    private final ExtratorDeTexto extrator;
    private final DivisorDeTexto divisor;
    private final RepositorioDeTrechos repositorio;
    private final Clock relogio;
    private final Supplier<String> novoId;

    public IngerirDocumento(
            ExtratorDeTexto extrator,
            DivisorDeTexto divisor,
            RepositorioDeTrechos repositorio,
            Clock relogio,
            Supplier<String> novoId) {
        this.extrator = Objects.requireNonNull(extrator);
        this.divisor = Objects.requireNonNull(divisor);
        this.repositorio = Objects.requireNonNull(repositorio);
        this.relogio = Objects.requireNonNull(relogio);
        this.novoId = Objects.requireNonNull(novoId);
    }

    public DocumentoIngerido executar(Solicitante solicitante, NovoDocumento documento) {
        if (!solicitante.perfil().gruposDeAcesso().contains(documento.grupo())) {
            throw new GrupoForaDoAlcanceException(solicitante.perfil(), documento.grupo());
        }
        String texto = extrator.extrair(documento.conteudo(), documento.nomeDoArquivo());
        if (texto == null || texto.isBlank()) {
            throw new DocumentoSemTextoException();
        }
        List<String> pedacos = divisor.dividir(MascaradorDePii.mascarar(texto));
        String titulo = MascaradorDePii.mascarar(documento.titulo());
        String id = novoId.get();
        Instant agora = relogio.instant();
        var trechos = new ArrayList<TrechoDeDocumento>(pedacos.size());
        for (int i = 0; i < pedacos.size(); i++) {
            trechos.add(new TrechoDeDocumento(
                    id, titulo, i, documento.grupo(), solicitante.sub(), agora, pedacos.get(i)));
        }
        repositorio.gravar(trechos);
        return new DocumentoIngerido(id, trechos.size());
    }
}
