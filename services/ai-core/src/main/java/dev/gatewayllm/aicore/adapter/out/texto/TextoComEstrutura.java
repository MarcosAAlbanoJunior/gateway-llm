package dev.gatewayllm.aicore.adapter.out.texto;

import java.util.regex.Pattern;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Transforma o XHTML do Tika em texto que guarda a estrutura: título vira uma linha com {@code #},
 * como em Markdown, e parágrafos ficam separados por uma linha em branco. É o que o
 * {@link DivisorPorEstrutura} lê. Só o DOCX traz os títulos marcados; no PDF e no texto puro ficam os
 * parágrafos.
 *
 * <p>Os marcadores de navegação de um PDF, que o Tika põe numa lista depois das páginas, ficam de
 * fora: repetem os títulos sem o conteúdo deles.
 */
final class TextoComEstrutura extends DefaultHandler {

    /** Em caracteres: o mesmo limite padrão do leitor Tika do Spring AI. */
    static final int MAIOR_TEXTO = 10_000_000;

    private static final Pattern QUEBRA_DE_LINHA = Pattern.compile("\\r\\n|\\R");

    private final StringBuilder texto = new StringBuilder();
    private boolean noCorpo;
    private boolean temPaginas;
    private int divs;
    private int listasDeMarcadores;
    private int inicioDoTitulo;
    private int inicioDoTextoDoTitulo;

    @Override
    public void startElement(String uri, String nome, String qualificado, Attributes atributos) throws SAXException {
        switch (nome) {
            case "body" -> noCorpo = true;
            case "div" -> {
                divs++;
                temPaginas |= "page".equals(atributos.getValue("class"));
            }
            case "ul" -> {
                if (listasDeMarcadores > 0 || temPaginas && divs == 0) {
                    listasDeMarcadores++;
                }
            }
            case "h1", "h2", "h3", "h4", "h5", "h6" -> {
                inicioDoTitulo = texto.length();
                acrescentar("\n\n" + "#".repeat(nome.charAt(1) - '0') + " ");
                inicioDoTextoDoTitulo = texto.length();
            }
            default -> { }
        }
    }

    @Override
    public void endElement(String uri, String nome, String qualificado) throws SAXException {
        switch (nome) {
            case "body" -> noCorpo = false;
            case "div" -> divs--;
            case "ul" -> listasDeMarcadores = Math.max(0, listasDeMarcadores - 1);
            case "h1", "h2", "h3", "h4", "h5", "h6" -> terminarTitulo();
            case "p", "table" -> acrescentar("\n\n");
            default -> { }
        }
    }

    /** O título ocupa uma linha só, e o vazio (comum em DOCX) não deixa um {@code #} solto. */
    private void terminarTitulo() throws SAXException {
        String titulo = texto.substring(inicioDoTextoDoTitulo);
        if (titulo.isBlank()) {
            texto.setLength(inicioDoTitulo);
        } else {
            texto.setLength(inicioDoTextoDoTitulo);
            acrescentar(QUEBRA_DE_LINHA.matcher(titulo.strip()).replaceAll(" "));
        }
        acrescentar("\n\n");
    }

    @Override
    public void characters(char[] ch, int inicio, int tamanho) throws SAXException {
        if (noCorpo && listasDeMarcadores == 0) {
            conferirLimite(tamanho);
            texto.append(ch, inicio, tamanho);
        }
    }

    @Override
    public void ignorableWhitespace(char[] ch, int inicio, int tamanho) throws SAXException {
        characters(ch, inicio, tamanho);
    }

    private void acrescentar(String parte) throws SAXException {
        conferirLimite(parte.length());
        texto.append(parte);
    }

    /** Um arquivo pequeno e muito comprimido pode render texto que não cabe na memória. */
    private void conferirLimite(int aMais) throws SAXException {
        if (texto.length() + aMais > MAIOR_TEXTO) {
            throw new SAXException("o texto do arquivo passa de " + MAIOR_TEXTO + " caracteres");
        }
    }

    /**
     * O texto lido, com {@code \n} em toda quebra e sem mais de uma linha em branco seguida. Vai linha
     * a linha, porque uma expressão regular com repetição aninhada trava ou estoura a pilha com muitos
     * espaços ou linhas vazias.
     */
    @Override
    public String toString() {
        var saida = new StringBuilder(texto.length());
        boolean emBranco = false;
        for (String linha : QUEBRA_DE_LINHA.split(texto)) {
            if (linha.isBlank()) {
                emBranco = true;
                continue;
            }
            if (!saida.isEmpty()) {
                saida.append(emBranco ? "\n\n" : "\n");
            }
            saida.append(linha.stripTrailing());
            emBranco = false;
        }
        return saida.toString().strip();
    }
}
