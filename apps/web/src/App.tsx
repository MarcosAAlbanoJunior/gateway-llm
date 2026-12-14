import { useEffect, useRef, useState, type FormEvent } from 'react';
import { buscarUsuario, SemSessao, sair, type Usuario } from './api.ts';
import { perguntar } from './chat.ts';

/** Uma troca da conversa. A resposta cresce enquanto o estado é "respondendo". */
interface Troca {
  id: number;
  pergunta: string;
  resposta: string;
  estado: 'respondendo' | 'pronta' | 'erro';
  erro?: string;
}

const LOGIN = '/api/auth/login';

interface Props {
  /** Troca de página; os testes passam um dublê. */
  navegar?: (url: string) => void;
}

export default function App({ navegar = (url) => window.location.assign(url) }: Props) {
  const [usuario, setUsuario] = useState<Usuario>();
  const [trocas, setTrocas] = useState<Troca[]>([]);
  const [pergunta, setPergunta] = useState('');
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
    buscarUsuario().then(setUsuario, tratar);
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
      await perguntar(texto, (trecho) => atualizar(id, (t) => ({ resposta: t.resposta + trecho })));
      atualizar(id, () => ({ estado: 'pronta' }));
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
    <main>
      <header>
        <h1>gateway-llm</h1>
        {usuario && (
          <div>
            <span>{usuario.perfil ? `${usuario.nome} (${usuario.perfil})` : usuario.nome}</span>
            <button type="button" onClick={sairDaSessao}>
              Sair
            </button>
          </div>
        )}
      </header>

      <ol>
        {trocas.map((t) => (
          <li key={t.id}>
            <p>
              <strong>Você:</strong> {t.pergunta}
            </p>
            {t.resposta && <p>{t.resposta}</p>}
            {t.estado === 'respondendo' && !t.resposta && <p>…</p>}
            {t.estado === 'erro' && <p role="alert">Não deu para terminar a resposta: {t.erro}</p>}
          </li>
        ))}
      </ol>

      <form onSubmit={enviar}>
        <label htmlFor="pergunta">Pergunta</label>
        <input id="pergunta" value={pergunta} onChange={(e) => setPergunta(e.target.value)} />
        <button type="submit" disabled={respondendo}>
          Perguntar
        </button>
      </form>
    </main>
  );
}
