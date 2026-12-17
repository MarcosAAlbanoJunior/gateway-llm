import { useState } from 'react';
import type { Fonte } from './contrato.ts';

/**
 * Painel de fontes de uma resposta: número da citação no texto, que é a posição na lista (ADR-0025), documento,
 * número do trecho, score e o excerto, que começa recolhido e expande ao clicar. Lê só o tipo Fonte do contrato (ADR-0013).
 */
export default function Fontes({ fontes }: { fontes: Fonte[] }) {
  const [abertos, setAbertos] = useState<ReadonlySet<string>>(new Set());
  const alternar = (chave: string) =>
    setAbertos((atuais) => {
      const novos = new Set(atuais);
      if (!novos.delete(chave)) novos.add(chave);
      return novos;
    });

  return (
    <ol className="fontes" aria-label="Fontes">
      {fontes.map((f, i) => {
        const chave = `${f.documentId}-${f.chunkIndex}`;
        const aberto = abertos.has(chave);
        return (
          <li key={chave} className="fonte">
            <div className="fonte-cabecalho">
              <span className="fonte-numero">[{i + 1}]</span>
              <span className="fonte-titulo">{f.title}</span>
              <span className="fonte-trecho">trecho {f.chunkIndex}</span>
              <span className="fonte-score" title="similaridade">
                {f.score.toFixed(2)}
              </span>
            </div>
            <button
              type="button"
              className={aberto ? 'fonte-excerto' : 'fonte-excerto recolhido'}
              aria-expanded={aberto}
              onClick={() => alternar(chave)}
            >
              {f.excerpt}
            </button>
          </li>
        );
      })}
    </ol>
  );
}
