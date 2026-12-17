# ADRs

| # | Título | Status | Resumo |
|---|---|---|---|
| [0001](0001-usar-java-25-com-spring-boot-4-2-e-spring-ai-2-1.md) | Usar Java 25 com Spring Boot 4.2 e Spring AI 2.1 no ai-core, via Maven Wrapper | Aceito | Java 25 LTS, Boot 4.2.0, Spring AI 2.1.0, build por ./mvnw. |
| [0002](0002-fixar-node-26-lts-com-mise.md) | Usar Node.js 26 (LTS) no web e no BFF, com a versão fixada por mise | Aceito | Node 26 em .node-version, lido por mise, CI e Docker. |
| [0003](0003-passar-toda-chamada-a-modelo-pelo-litellm.md) | Passar toda chamada a modelo pelo LiteLLM Proxy | Aceito | Só o ai-core conhece o gateway; nenhum módulo fala com provedor. |
| [0004](0004-usar-pgvector-como-banco-vetorial.md) | Usar PostgreSQL com pgvector como banco vetorial | Aceito | Um banco para vetores, auditoria e cache. |
| [0005](0005-aplicar-controle-de-acesso-na-busca.md) | Aplicar o controle de acesso na query de busca, nunca no prompt | Aceito | Filtro por access_group na query do pgvector. |
| [0006](0006-exigir-score-minimo-antes-de-chamar-o-modelo.md) | Exigir score mínimo antes de chamar o modelo | Substituído por ADR-0023 | Abaixo do mínimo, "não encontrei" sem chamar o modelo. |
| [0007](0007-gravar-auditoria-de-recuperacao-em-tabela-propria.md) | Gravar a auditoria de recuperação em tabela própria | Aceito | retrieval_audit por trace_id; traces têm retenção curta. |
| [0008](0008-autenticar-com-keycloak-via-oidc-no-bff.md) | Autenticar com Keycloak via OIDC no BFF, com sessão em cookie | Aceito | BFF confidential, tokens no servidor, cookie httpOnly. |
| [0009](0009-validar-o-jwt-no-ai-core.md) | Repassar o access token ao ai-core e validá-lo lá | Aceito | ai-core é resource server e exige aud=ai-core. |
| [0010](0010-mapear-perfil-unico-para-grupos-no-dominio.md) | Dar um perfil por usuário e mapear para grupos no domínio | Aceito | Um realm role; mapeamento hierárquico por função pura. |
| [0011](0011-restringir-upload-aos-grupos-visiveis.md) | Aceitar upload só para grupos visíveis e registrar o autor pelo sub | Aceito | 403 fora do alcance; uploaded_by é o sub. |
| [0012](0012-cache-semantico-no-ai-core-com-perfil-na-chave.md) | Fazer o cache semântico no ai-core, com o perfil na chave | Aceito | Antes da busca; CI falha com falso acerto. |
| [0013](0013-separar-web-e-bff-na-mesma-origem.md) | Separar web e BFF e servi-los na mesma origem pelo BFF | Aceito | npm workspaces; BFF serve o build do web e /api. |
| [0014](0014-chaves-virtuais-do-litellm-por-perfil-e-ingestao.md) | Usar uma chave virtual do LiteLLM por perfil e uma para ingestão | Aceito | Chave pelo perfil; ingestão separada; master key só no provisionamento. |
| [0015](0015-mascarar-pii-na-ingestao.md) | Mascarar PII na ingestão e na pergunta, e desligar o log do LiteLLM | Aceito | Banco só com texto mascarado; LiteLLM sem log de mensagens. |
| [0016](0016-versionar-o-schema-do-aicore-com-flyway.md) | Versionar o schema do banco aicore com Flyway | Aceito | Flyway cria o schema; PgVectorStore sem initialize-schema; dimensão por EMBEDDING_DIMENSION. |
| [0017](0017-dividir-documentos-pela-estrutura.md) | Dividir documentos pela estrutura, com teto de tokens | Aceito | Uma seção por trecho, com o título e teto de 200 tokens; medido contra corte fixo e semântica. |
| [0018](0018-usar-o-embeddinggemma-como-modelo-de-embedding.md) | Usar o embeddinggemma como modelo de embedding | Aceito | Multilíngue e com prefixos: acha o trecho certo no top-4 em todas as perguntas do dataset; a busca só vê trechos do modelo em uso |
| [0019](0019-propagar-o-trace-sem-registrar-conteudo.md) | Propagar um trace por pergunta, com instrumentação que não registra conteúdo | Aceito | Span à mão no BFF e observações do Spring AI no ai-core, menos as que levariam texto |
| [0020](0020-por-na-pergunta-o-assunto-da-conversa.md) | Pôr na pergunta de continuação o assunto que falta, achado pelo modelo de chat | Substituído por ADR-0021 | O modelo diz só o assunto; as palavras do usuário não mudam. Medido contra reescrever e juntar a pergunta anterior. |
| [0021](0021-mandar-o-assunto-em-linha-propria.md) | Usar o assunto da conversa na busca e mandá-lo em linha própria ao modelo que responde | Aceito | Colado na pergunta, gerava resposta que nega o documento. Medido contra não mandar e pôr entre parênteses. |
| [0022](0022-responder-com-temperatura-0.md) | Responder com temperatura 0, configurável | Aceito | `CHAT_TEMPERATURE`; com a do modelo, a mesma pergunta ora acertava, ora negava o documento. |
| [0023](0023-responder-perguntas-gerais-e-conversa.md) | Responder perguntas gerais e conversa, distinguindo-as das perguntas sobre a empresa | Aceito | Sem trecho que sirva, o modelo classifica a pergunta; a da empresa continua "não encontrei". Evento final com a origem. |
| [0024](0024-explicar-sem-base-nos-documentos.md) | Explicar em termos gerais o que os documentos não respondem, conferindo a explicação no código | Aceito | O modelo sinaliza que os trechos não respondem; a explicação geral sai sem dado, lei, nome ou regra da empresa. |
| [0025](0025-mostrar-so-as-fontes-citadas.md) | Mostrar só as fontes citadas, renumeradas na ordem em que aparecem | Aceito | Citação inexistente sai do texto; sem citação, vai o trecho mais parecido com a resposta. |
| [0026](0026-ler-o-documento-inteiro-quando-a-pergunta-e-ampla.md) | Ler o documento inteiro quando a pergunta é ampla ou os trechos não respondem | Aceito | Segunda busca no documento que mais casou, com limite de buscas, trechos e tempo. Medido contra mais trechos, vizinhos e ferramenta. |
| [0027](0027-falhar-rapido-com-o-modelo-fora-do-ar.md) | Falhar rápido quando o modelo está fora do ar | Aceito | Erro 5xx ou falta de conexão interrompe a pergunta; tempo esgotado não. Sem novas tentativas no LiteLLM, e limites configuráveis. |
