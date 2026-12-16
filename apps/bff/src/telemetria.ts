import { SpanKind, SpanStatusCode, trace, type Span, type Tracer } from '@opentelemetry/api';
import { OTLPTraceExporter } from '@opentelemetry/exporter-trace-otlp-http';
import { resourceFromAttributes } from '@opentelemetry/resources';
import { BasicTracerProvider, BatchSpanProcessor, type SpanProcessor } from '@opentelemetry/sdk-trace-base';
import type { FastifyInstance, FastifyRequest } from 'fastify';

/**
 * Traces do BFF (§6.1): um span por requisição de /api, que o ai-core continua. Feito à mão, e não pela
 * instrumentação automática de HTTP, porque ela registra a URL inteira, e a do callback leva o código
 * de login. Aqui só entram o método, a rota e o status.
 */
export function criarTelemetria(processador: SpanProcessor): { tracer: Tracer; encerrar: () => Promise<void> } {
  const provedor = new BasicTracerProvider({
    resource: resourceFromAttributes({ 'service.name': 'bff' }),
    spanProcessors: [processador],
  });
  return { tracer: provedor.getTracer('bff'), encerrar: () => provedor.shutdown() };
}

/** Envia em lotes, fora do caminho da requisição. Com o collector fora do ar, os spans se perdem. */
export function exportarPara(urlDoCollector: string): SpanProcessor {
  return new BatchSpanProcessor(new OTLPTraceExporter({ url: `${urlDoCollector.replace(/\/+$/, '')}/v1/traces` }));
}

const spans = new WeakMap<FastifyRequest, Span>();

/**
 * Decide pela rota que o Fastify achou, e não só pelo caminho recebido: ele decodifica antes de casar,
 * e /%61pi/me também chega a /api/me. O caminho cru cobre o /api que não tem rota.
 */
export function ehDaApi(req: FastifyRequest): boolean {
  return Boolean(req.routeOptions.url?.startsWith('/api/')) || req.url.startsWith('/api/');
}

/** Precisa vir antes dos outros hooks, para o span cobrir também a checagem da sessão. */
export function rastrear(app: FastifyInstance, tracer: Tracer): void {
  app.addHook('onRequest', async (req, reply) => {
    if (!ehDaApi(req)) return;
    // Sem rota (404), o nome é só o método: o caminho pedido é texto livre.
    const rota = req.routeOptions.url;
    const span = tracer.startSpan(rota ? `${req.method} ${rota}` : req.method, {
      kind: SpanKind.SERVER,
      attributes: { 'http.request.method': req.method, ...(rota && { 'http.route': rota }) },
    });
    spans.set(req, span);
    // No streaming a resposta só acaba quando a conexão fecha, inclusive se o cliente desistir.
    reply.raw.once('close', () => {
      const { headersSent, statusCode, writableFinished } = reply.raw;
      // Sem cabeçalho enviado não houve resposta, e o statusCode é só o 200 inicial do Node.
      if (headersSent) span.setAttribute('http.response.status_code', statusCode);
      // Interrompida: o cliente desistiu ou o ai-core caiu no meio do streaming.
      if (!writableFinished) span.setAttribute('error.type', 'resposta_interrompida');
      if (!writableFinished || statusCode >= 500) span.setStatus({ code: SpanStatusCode.ERROR });
      span.end();
    });
  });
}

/** Cabeçalho que faz o ai-core continuar o trace da requisição; vazio sem telemetria. */
export function cabecalhoDoTrace(req: FastifyRequest): { traceparent?: string } {
  const contexto = spans.get(req)?.spanContext();
  if (!contexto || !trace.isSpanContextValid(contexto)) return {};
  return { traceparent: `00-${contexto.traceId}-${contexto.spanId}-${contexto.traceFlags.toString(16).padStart(2, '0')}` };
}
