// @vitest-environment node
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { decodificarEventoFinal } from './contrato.ts';

// O mesmo JSON que o teste de contrato do ai-core fixa (ChatHttpTest). Se um lado mudar o
// formato, um dos dois testes quebra.
const contrato = readFileSync(
  new URL('../../../services/ai-core/src/test/resources/contrato/evento-final.json', import.meta.url),
  'utf8',
);

describe('evento final do POST /chat (§5.3)', () => {
  it('decodifica o evento fixado no teste de contrato do ai-core', () => {
    expect(decodificarEventoFinal(contrato)).toEqual({
      traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
      model: 'chat',
      promptVersion: 'chat-v1',
      usage: { inputTokens: 12, outputTokens: 3 },
      sources: [],
      answeredWithoutModel: false,
      servedFromCache: false,
    });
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
