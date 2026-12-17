import { useEffect, useRef, useState, type FormEvent } from 'react';
import { buscarUsuario, SemSessao, sair, type Usuario } from './api.ts';
import { perguntar } from './chat.ts';
import type { Fonte, Origem } from './contrato.ts';
import Fontes from './Fontes.tsx';
import Upload from './Upload.tsx';

/** Uma troca da conversa. A resposta cresce enquanto o estado é "respondendo". */
interface Troca {
  id: number;
  pergunta: string;
  resposta: string;
  estado: 'respondendo' | 'pronta' | 'erro';
  erro?: string;
  /** Trechos de documento que a resposta citou, do evento final. */
  fontes?: Fonte[];
  origem?: Origem;
  incompleta?: boolean;
  /** O que o ai-core tirou da conversa para entender a pergunta. */
  assunto?: string | null;
}

const LOGIN = '/api/auth/login';
/** Gravada no localStorage quando a sessão acaba, para as outras abas limparem a conversa delas. */
const SAIDA = 'gateway-llm:saida';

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

  // A conversa vai com a próxima pergunta: não pode passar para quem entrar depois, nem em outra aba.
  function encerrarConversa() {
    setTrocas([]);
    try {
      localStorage.setItem(SAIDA, String(Date.now()));
    } catch {
      // Sem armazenamento não há como avisar as outras abas; sair não pode depender disso.
    }
  }

  // Erro de qualquer /api: sem sessão vai para o login; o resto devolve a mensagem.
  function tratar(erro: unknown): string | undefined {
    if (erro instanceof SemSessao) {
      encerrarConversa();
      navegar(LOGIN);
      return undefined;
    }
    return erro instanceof Error ? erro.message : String(erro);
  }

  useEffect(() => {
    buscarUsuario().then(setUsuario, (erro) => setErroDoUsuario(tratar(erro)));
  }, []);

  useEffect(() => {
    const aoSairEmOutraAba = (e: StorageEvent) => {
      if (e.key === SAIDA) setTrocas([]);
    };
    window.addEventListener('storage', aoSairEmOutraAba);
    return () => window.removeEventListener('storage', aoSairEmOutraAba);
  }, []);

  const atualizar = (id: number, mudanca: (t: Troca) => Partial<Troca>) =>
    setTrocas((atuais) => atuais.map((t) => (t.id === id ? { ...t, ...mudanca(t) } : t)));

  async function enviar(evento: FormEvent) {
    evento.preventDefault();
    const texto = pergunta.trim();
    if (!texto || respondendo) return;
    const anteriores = trocas.filter((t) => t.estado === 'pronta').map((t) => ({
      // Com o assunto, uma sequência de continuações não o perde quando a pergunta que o disse sai do limite.
      question: t.assunto ? `${t.assunto}: ${t.pergunta}` : t.pergunta,
      answer: t.resposta,
      origin: t.origem ?? 'not_found',
    }));
    const id = proximoId.current++;
    setTrocas((atuais) => [...atuais, { id, pergunta: texto, resposta: '', estado: 'respondendo' }]);
    setPergunta('');
    try {
      const final = await perguntar(texto, anteriores, (trecho) => atualizar(id, (t) => ({ resposta: t.resposta + trecho })));
      atualizar(id, () => ({
        estado: 'pronta',
        fontes: final.sources,
        origem: final.origin,
        incompleta: final.incomplete,
        assunto: final.subject,
      }));
    } catch (erro) {
      const mensagem = tratar(erro);
      atualizar(id, () => ({ estado: 'erro', erro: mensagem ?? 'sessão encerrada' }));
    }
  }

  async function sairDaSessao() {
    try {
      const destino = await sair();
      encerrarConversa();
      navegar(destino);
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

      {tela === 'upload' && usuario && <Upload grupos={usuario.grupos} aoSemSessao={() => { encerrarConversa(); navegar(LOGIN); }} />}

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
                {t.assunto && <p className="assunto">Entendi que é sobre: {t.assunto}</p>}
                {t.resposta && <p className="balao balao-resposta">{t.resposta}</p>}
                {t.origem === 'documents' && <p className="origem">Com base nos documentos</p>}
                {t.incompleta && (
                  <p className="origem">O documento é longo e não foi lido inteiro: a resposta pode estar incompleta.</p>
                )}
                {t.fontes && t.fontes.length > 0 && <Fontes fontes={t.fontes} />}
                {t.origem === 'general' && <p className="origem">Conhecimento geral, não é regra da empresa.</p>}
                {t.origem === 'not_found' && <p className="origem">Não encontrei isso nos documentos. Confirme com o RH.</p>}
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
