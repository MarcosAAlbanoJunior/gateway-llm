import { SemSessao } from './api.ts';

/** Resposta de POST /api/documents. */
export interface DocumentoEnviado {
  documentId: string;
  chunks: number;
}

/** O servidor recusou o upload; o status escolhe a mensagem na tela. */
export class EnvioRecusado extends Error {
  constructor(readonly status: number) {
    super(`o servidor respondeu ${status}`);
  }
}

/**
 * Envia o arquivo para o grupo escolhido (ADR-0011). Título vazio não vai: o ai-core usa o nome do
 * arquivo. 401 lança SemSessao; outra recusa lança EnvioRecusado com o status.
 */
export async function enviarDocumento(arquivo: File, grupo: string, titulo: string): Promise<DocumentoEnviado> {
  const form = new FormData();
  form.append('file', arquivo, arquivo.name);
  form.append('accessGroup', grupo);
  if (titulo.trim()) form.append('title', titulo.trim());
  const resposta = await fetch('/api/documents', { method: 'POST', body: form });
  if (resposta.status === 401) throw new SemSessao();
  if (!resposta.ok) throw new EnvioRecusado(resposta.status);
  return (await resposta.json()) as DocumentoEnviado;
}
