"""Cria as chaves virtuais do LiteLLM com os valores do .env (ADR-0014).

Roda no serviço one-shot litellm-keys do compose, depois do litellm saudável, e é o único lugar,
além do próprio LiteLLM, que usa a master key. Idempotente: uma chave que já existe fica como está.
Se o valor de uma chave mudou no .env, a chave antiga com o mesmo alias é apagada e a nova criada.

Sem orçamento, rate limit nem fallback nesta fase: a Fase 4 acrescenta os limites às mesmas chaves.
Usa só a biblioteca padrão, porque roda com o python da imagem do LiteLLM.
"""

import hashlib
import json
import os
import sys
import urllib.error
import urllib.request

URL = os.environ["LITELLM_URL"].rstrip("/")
MASTER = os.environ["LITELLM_MASTER_KEY"]
MODELOS = ["chat", "embedding"]
CHAVES = {
    "analista": os.environ["LITELLM_KEY_ANALISTA"],
    "gestor": os.environ["LITELLM_KEY_GESTOR"],
    "ingestao": os.environ["LITELLM_KEY_INGESTAO"],
}


def chamar(metodo, caminho, corpo=None):
    dados = json.dumps(corpo).encode() if corpo is not None else None
    req = urllib.request.Request(
        URL + caminho,
        data=dados,
        method=metodo,
        headers={"Authorization": f"Bearer {MASTER}", "Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, json.loads(resp.read() or b"{}")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="replace")


def tokens_do_alias(alias):
    """Hashes (sha256) das chaves com esse alias, lidos do banco.

    Não usa /key/info: ele responde pelo cache do proxy, que ainda tem chaves já apagadas.
    """
    status, corpo = chamar(
        "GET", "/key/list?return_full_object=true&key_alias=" + urllib.request.quote(alias)
    )
    if status != 200:
        sys.exit(f"listar chaves {alias}: falhou ({status}): {corpo}")
    return [k["token"] for k in corpo.get("keys", [])]


def main():
    for alias, chave in CHAVES.items():
        if not chave.startswith("sk-"):
            sys.exit(f"a chave {alias} precisa começar com sk-")
        tokens = tokens_do_alias(alias)
        if tokens == [hashlib.sha256(chave.encode()).hexdigest()]:
            print(f"chave {alias}: já existe")
            continue
        # Um valor antigo com o mesmo alias (o .env mudou) sai antes de criar o novo.
        if tokens:
            chamar("POST", "/key/delete", {"keys": tokens})
            print(f"chave {alias}: valor antigo apagado")
        status, corpo = chamar(
            "POST", "/key/generate", {"key": chave, "key_alias": alias, "models": MODELOS}
        )
        if status != 200:
            sys.exit(f"chave {alias}: falhou ({status}): {corpo}")
        print(f"chave {alias}: criada")


if __name__ == "__main__":
    main()
