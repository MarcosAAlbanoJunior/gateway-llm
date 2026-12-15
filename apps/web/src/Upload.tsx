import { useState, type FormEvent } from 'react';
import { SemSessao } from './api.ts';
import { enviarDocumento, EnvioRecusado, type DocumentoEnviado } from './documentos.ts';

/** Mensagem de cada recusa do upload; o 401 não aparece aqui, ele leva ao login. */
const MENSAGENS: Record<number, string> = {
  403: 'Seu perfil não pode enviar para esse grupo.',
  413: 'O arquivo passa do tamanho máximo permitido.',
  415: 'Tipo de arquivo não suportado. Envie texto, PDF ou DOCX.',
  422: 'O arquivo não tem texto que dê para extrair (um PDF escaneado, por exemplo).',
};

interface Props {
  /** Grupos do /api/me: o web não sabe quais grupos cada perfil enxerga (ADR-0010). */
  grupos: string[];
  /** Sessão expirou: o App leva ao login. */
  aoSemSessao: () => void;
}

type Estado =
  | { tipo: 'parado' }
  | { tipo: 'enviando' }
  | { tipo: 'enviado'; titulo: string; documento: DocumentoEnviado }
  | { tipo: 'erro'; mensagem: string };

export default function Upload({ grupos, aoSemSessao }: Props) {
  const [arquivo, setArquivo] = useState<File>();
  const [grupo, setGrupo] = useState(grupos[0] ?? '');
  const [titulo, setTitulo] = useState('');
  const [estado, setEstado] = useState<Estado>({ tipo: 'parado' });
  const enviando = estado.tipo === 'enviando';

  async function enviar(evento: FormEvent) {
    evento.preventDefault();
    if (!arquivo || !grupo || enviando) return;
    setEstado({ tipo: 'enviando' });
    try {
      const documento = await enviarDocumento(arquivo, grupo, titulo);
      setEstado({ tipo: 'enviado', titulo: titulo.trim() || arquivo.name, documento });
    } catch (erro) {
      if (erro instanceof SemSessao) {
        setEstado({ tipo: 'parado' });
        aoSemSessao();
        return;
      }
      const mensagem =
        erro instanceof EnvioRecusado
          ? (MENSAGENS[erro.status] ?? `Não deu para enviar: ${erro.message}.`)
          : `Não deu para enviar: ${erro instanceof Error ? erro.message : String(erro)}.`;
      setEstado({ tipo: 'erro', mensagem });
    }
  }

  return (
    <section className="upload">
      <h2>Enviar documento</h2>
      <p className="upload-ajuda">Texto, PDF ou DOCX. Só quem enxerga o grupo escolhido recebe trechos do documento.</p>
      <form className="upload-form" onSubmit={enviar}>
        <label htmlFor="arquivo">Arquivo</label>
        <input
          id="arquivo"
          type="file"
          accept=".txt,.pdf,.docx,text/plain,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document"
          onChange={(e) => setArquivo(e.target.files?.[0])}
        />
        <label htmlFor="grupo">Grupo de acesso</label>
        <select id="grupo" value={grupo} onChange={(e) => setGrupo(e.target.value)}>
          {grupos.map((g) => (
            <option key={g} value={g}>
              {g}
            </option>
          ))}
        </select>
        <label htmlFor="titulo">Título (opcional)</label>
        <input id="titulo" value={titulo} autoComplete="off" onChange={(e) => setTitulo(e.target.value)} />
        <button type="submit" className="botao-primario" disabled={enviando || !arquivo}>
          {enviando ? 'Enviando…' : 'Enviar'}
        </button>
      </form>
      {estado.tipo === 'enviado' && (
        <p role="status" className="upload-resultado">
          <strong>{estado.titulo}</strong> foi gravado em {estado.documento.chunks}{' '}
          {estado.documento.chunks === 1 ? 'trecho' : 'trechos'}. Id: <code>{estado.documento.documentId}</code>
        </p>
      )}
      {estado.tipo === 'erro' && (
        <p role="alert" className="erro">
          {estado.mensagem}
        </p>
      )}
    </section>
  );
}
