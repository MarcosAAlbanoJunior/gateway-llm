import { useState, type FormEvent } from 'react';
import { perguntar } from './chat.ts';

export default function App() {
  const [pergunta, setPergunta] = useState('');
  const [resposta, setResposta] = useState('');
  const [erro, setErro] = useState<string>();

  async function enviar(evento: FormEvent) {
    evento.preventDefault();
    setResposta('');
    setErro(undefined);
    try {
      await perguntar(pergunta, (trecho) => setResposta((anterior) => anterior + trecho));
    } catch (e) {
      setErro(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <main>
      <header>
        <h1>gateway-llm</h1>
        <a href="/api/auth/login">Entrar</a>
      </header>
      <form onSubmit={enviar}>
        <label htmlFor="pergunta">Pergunta</label>
        <input id="pergunta" value={pergunta} onChange={(e) => setPergunta(e.target.value)} />
        <button type="submit">Perguntar</button>
      </form>
      {resposta && <p>{resposta}</p>}
      {erro && <p role="alert">{erro}</p>}
    </main>
  );
}
