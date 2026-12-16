import type { FastifyInstance } from 'fastify';

/** Somados, ficam abaixo dos 10 s que o Docker espera entre o SIGTERM e o SIGKILL. */
const ESPERA_PELAS_RESPOSTAS_MS = 7_000;
const ESPERA_PELO_FIM_DOS_SPANS_MS = 200;
const ESPERA_PELO_ENVIO_MS = 1_500;

const esperar = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));

/**
 * Deixa as respostas em andamento terminarem, corta as que passam do limite e só então manda os spans,
 * que acabam junto com as respostas.
 */
export async function desligar(
  app: FastifyInstance,
  encerrarTelemetria: () => Promise<void>,
  esperaPelasRespostasMs = ESPERA_PELAS_RESPOSTAS_MS,
): Promise<void> {
  const fechado = app.close();
  await Promise.race([fechado, esperar(esperaPelasRespostasMs)]);
  app.server.closeAllConnections();
  // close() resolve antes de cada resposta cortada emitir o próprio 'close', que é quando o span termina.
  await esperar(ESPERA_PELO_FIM_DOS_SPANS_MS);
  await Promise.race([encerrarTelemetria(), esperar(ESPERA_PELO_ENVIO_MS)]).catch(() => {});
}
