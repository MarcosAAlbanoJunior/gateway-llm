# web

Tela de chat em React + Vite. Não toca em token: a sessão é um cookie do BFF (ADR-0008), que serve
este build na mesma origem (ADR-0013).

```sh
npm test -w apps/web          # vitest
npm run build -w apps/web     # typecheck + build em dist/, servido pelo BFF
npm run dev -w apps/web       # Vite com proxy de /api para o BFF na 3000
```
