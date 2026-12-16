package dev.gatewayllm.aicore.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** O que muda o vetor de um trecho muda a etiqueta, e a busca deixa de ver os trechos antigos (ADR-0018). */
class EtiquetaDoEmbeddingTest {

    @Test
    void semPrefixoDeveSerSoONomeDoModelo() {
        assertThat(AiCoreConfig.etiquetaDoEmbedding("nomic-embed-text", "")).isEqualTo("nomic-embed-text");
    }

    /** Sem a variável, o Spring entrega o texto do placeholder, que viraria prefixo ou etiqueta. */
    @Test
    void deveRecusarVariavelQueFaltaNoAmbienteEAceitarAVazia() {
        assertThatThrownBy(() -> AiCoreConfig.exigir("${EMBEDDING_QUERY_PREFIX}", "EMBEDDING_QUERY_PREFIX"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("EMBEDDING_QUERY_PREFIX");
        AiCoreConfig.exigir("", "EMBEDDING_QUERY_PREFIX");
        AiCoreConfig.exigir("task: search result | query: ", "EMBEDDING_QUERY_PREFIX");
    }

    @Test
    void deveMudarComOPrefixoDoTrecho() {
        assertThat(AiCoreConfig.etiquetaDoEmbedding("embeddinggemma", "title: none | text: "))
                .isEqualTo("embeddinggemma [title: none | text: ]")
                .isNotEqualTo(AiCoreConfig.etiquetaDoEmbedding("embeddinggemma", "title: none | text:"));
    }
}
