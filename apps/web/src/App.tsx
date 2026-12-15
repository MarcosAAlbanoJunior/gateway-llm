import { useEffect, useRef, useState, type FormEvent } from 'react';
import { buscarUsuario, SemSessao, sair, type Usuario } from './api.ts';
import { perguntar } from './chat.ts';
import type { Fonte } from './contrato.ts';
import Upload from './Upload.tsx';

/** Uma troca da conversa. A resposta cresce enquanto o estado é "respondendo". */
interface Troca {
  id: number;
  pergunta: string;
  resposta: string;
  estado: 'respondendo' | 'pronta' | 'erro';
  erro?: string;
  /** Trechos de documento usados na resposta, do evento final. */
  fontes?: Fonte[];
}

const LOGIN = '/api/auth/login';

interface Props {
  /** Troca de página; os testes passam um dublê. */
  navegar?: (url: string) => void;
}

export default function App({ navegar = (url) => window.location.assign(url) }: Props) {
  const [usuario, setUsuario] = useState<Usuario>();
  /** /api/me falhou por outro motivo que não a sessão (ex.: ai-core fora do ar). */
  const [erroDoUsuario, setErroDoUsuario] = useState<string>();
  const [trocas, setTrocas] = useState<Troca[]>([]);
  const [pergunta, setPergunta] = useState('');
  const [tela, setTela] = useState<'chat' | 'upload'>('chat');
  const proximoId = useRef(1);
  const respondendo = trocas.some((t) => t.estado === 'respondendo');

  // Erro de qualquer /api: sem sessão vai para o login; o resto devolve a mensagem.
  function tratar(erro: unknown): string | undefined {
    if (erro instanceof SemSessao) {
      navegar(LOGIN);
      return undefined;
    }
    return erro instanceof Error ? erro.message : String(erro);
  }

  useEffect(() => {
    buscarUsuario().then(setUsuario, (erro) => setErroDoUsuario(tratar(erro)));
  }, []);

  const atualizar = (id: number, mudanca: (t: Troca) => Partial<Troca>) =>
    setTrocas((atuais) => atuais.map((t) => (t.id === id ? { ...t, ...mudanca(t) } : t)));

  async function enviar(evento: FormEvent) {
    evento.preventDefault();
    const texto = pergunta.trim();
    if (!texto || respondendo) return;
    const id = proximoId.current++;
    setTrocas((atuais) => [...atuais, { id, pergunta: texto, resposta: '', estado: 'respondendo' }]);
    setPergunta('');
    try {
      const final = await perguntar(texto, (trecho) => atualizar(id, (t) => ({ resposta: t.resposta + trecho })));
      atualizar(id, () => ({ estado: 'pronta', fontes: final.sources }));
    } catch (erro) {
      const mensagem = tratar(erro);
      atualizar(id, () => ({ estado: 'erro', erro: mensagem ?? 'sessão encerrada' }));
    }
  }

  async function sairDaSessao() {
    try {
      navegar(await sair());
    } catch (erro) {
      tratar(erro);
    }
  }

  return (
    <main className="app">
      <header className="topo">
        <div className="marca">
          <span className="marca-icone" aria-hidden="true">◆</span>
          <h1>gateway-llm</h1>
        </div>
        {usuario && (
          <div className="usuario">
            <span className="usuario-avatar" aria-hidden="true">
              {usuario.nome.slice(0, 1).toUpperCase()}
            </span>
            <span className="usuario-nome">{`${usuario.nome} (${usuario.perfil})`}</span>
            <button type="button" className="botao-secundario" onClick={() => setTela(tela === 'chat' ? 'upload' : 'chat')}>
              {tela === 'chat' ? 'Enviar documento' : 'Voltar ao chat'}
            </button>
            <button type="button" className="botao-secundario" onClick={sairDaSessao}>
              Sair
            </button>
          </div>
        )}
        {!usuario && erroDoUsuario && (
          <div className="usuario">
            <button type="button" className="botao-secundario" onClick={sairDaSessao}>
              Sair
            </button>
          </div>
        )}
      </header>

      {!usuario && erroDoUsuario && (
        <p role="alert" className="erro erro-do-perfil">
          Não deu para carregar o seu perfil: {erroDoUsuario}. Tente recarregar a página.
        </p>
      )}

      {tela === 'upload' && usuario && <Upload grupos={usuario.grupos} aoSemSessao={() => navegar(LOGIN)} />}

      {tela === 'chat' && (
        <>
        <section className="conversa-area">
          {trocas.length === 0 && (
            <div className="vazio">
              <p className="vazio-titulo">Como posso ajudar?</p>
              <p className="vazio-texto">Faça uma pergunta. A resposta chega aos poucos, enquanto o modelo escreve.</p>
            </div>
          )}
          <ol className="conversa">
            {trocas.map((t) => (
              <li key={t.id} className={`troca troca-${t.estado}`}>
                <p className="balao balao-pergunta">{t.pergunta}</p>
                {t.resposta && <p className="balao balao-resposta">{t.resposta}</p>}
                {t.fontes && t.fontes.length > 0 && (
                  <ol className="fontes" aria-label="Fontes">
                    {t.fontes.map((f) => (
                      <li key={`${f.documentId}-${f.chunkIndex}`}>
                        <span className="fonte-titulo">{f.title}</span> · <span className="fonte-score">{f.score.toFixed(2)}</span>
                      </li>
                    ))}
                  </ol>
                )}
                {t.estado === 'respondendo' && !t.resposta && (
                  <p className="balao balao-resposta digitando" aria-label="respondendo">
                    <span />
                    <span />
                    <span />
                  </p>
                )}
                {t.estado === 'erro' && (
                  <p role="alert" className="erro">
                    Não deu para terminar a resposta: {t.erro}
                  </p>
                )}
              </li>
            ))}
          </ol>
        </section>

        <form className="compositor" onSubmit={enviar}>
          <label htmlFor="pergunta" className="so-leitor-de-tela">
            Pergunta
          </label>
          <input
            id="pergunta"
            value={pergunta}
            placeholder="Escreva sua pergunta…"
            autoComplete="off"
            onChange={(e) => setPergunta(e.target.value)}
          />
          <button type="submit" className="botao-primario" disabled={respondendo}>
            Perguntar
          </button>
        </form>
        </>
      )}
    </main>
  );
}
