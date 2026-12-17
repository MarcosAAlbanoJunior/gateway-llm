// @vitest-environment node
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { decodificarEventoFinal } from './contrato.ts';

// Os mesmos JSONs que o teste de contrato do ai-core fixa (ChatHttpTest). Se um lado mudar o
// formato, um dos dois testes quebra.
const lerContrato = (nome: string) =>
  readFileSync(new URL(`../../../services/ai-core/src/test/resources/contrato/${nome}`, import.meta.url), 'utf8');
const contrato = lerContrato('evento-final-sem-modelo.json');
const contratoComFontes = lerContrato('evento-final-com-fontes.json');

describe('evento final do POST /chat (§5.3)', () => {
  it('decodifica o evento sem modelo fixado no teste de contrato do ai-core', () => {
    expect(decodificarEventoFinal(contrato)).toEqual({
      traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
      model: '',
      promptVersion: 'rag-v5',
      usage: { inputTokens: 0, outputTokens: 0 },
      sources: [],
      answeredWithoutModel: true,
      servedFromCache: false,
      incomplete: false,
      subject: null,
      origin: 'not_found',
    });
  });

  it('decodifica o evento com fontes fixado no teste de contrato do ai-core', () => {
    expect(decodificarEventoFinal(contratoComFontes)).toEqual({
      traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
      model: 'chat',
      promptVersion: 'rag-v5',
      usage: { inputTokens: 12, outputTokens: 3 },
      sources: [{
        documentId: 'doc-123',
        title: 'Política de limites PIX',
        chunkIndex: 4,
        score: 0.87,
        excerpt: 'O limite diário no período noturno é de R$ 1.000,00.',
      }],
      answeredWithoutModel: false,
      servedFromCache: false,
      incomplete: false,
      subject: null,
      origin: 'documents',
    });
  });

  it('decodifica o assunto de uma pergunta de continuação', () => {
    expect(decodificarEventoFinal(lerContrato('evento-final-continuacao.json')).subject).toBe('limite do PIX noturno');
  });

  it('decodifica a origem de uma resposta de conhecimento geral', () => {
    expect(decodificarEventoFinal(lerContrato('evento-final-geral.json')).origin).toBe('general');
  });

  it('recusa uma origem que não está no contrato', () => {
    expect(() => decodificarEventoFinal(JSON.stringify({ ...JSON.parse(contrato), origin: 'internet' }))).toThrow(/origin/);
  });

  it('recusa um assunto que não é texto nem nulo', () => {
    expect(() => decodificarEventoFinal(JSON.stringify({ ...JSON.parse(contrato), subject: 1 }))).toThrow(/subject/);
  });

  it('decodifica fontes no formato da §5.3', () => {
    const comFonte = { ...JSON.parse(contrato), sources: [
      { documentId: 'doc-123', title: 'Política', chunkIndex: 4, score: 0.87, excerpt: 'O limite…' },
    ] };

    expect(decodificarEventoFinal(JSON.stringify(comFonte)).sources[0]?.chunkIndex).toBe(4);
  });

  it('recusa um evento sem um campo do contrato', () => {
    const { usage: _, ...semUsage } = JSON.parse(contrato);

    expect(() => decodificarEventoFinal(JSON.stringify(semUsage))).toThrow(/usage/);
  });

  it('recusa um campo com o tipo errado', () => {
    expect(() => decodificarEventoFinal(JSON.stringify({ ...JSON.parse(contrato), servedFromCache: 'não' })))
      .toThrow(/servedFromCache/);
  });
});
