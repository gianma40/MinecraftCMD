import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser JSON minimale, senza dipendenze esterne, sufficiente per leggere
 * il version manifest e i file di versione di Mojang (piston-meta).
 *
 * PERCHE' un parser scritto a mano invece di usare una libreria (Gson,
 * org.json, ecc.): questa classe serve proprio a scaricare le librerie,
 * quindi non puo' dipendere da una libreria che a sua volta andrebbe
 * scaricata prima. E' un parser "quanto basta": copre oggetti, array,
 * stringhe (con escape standard), numeri, booleani e null - tutto cio'
 * che serve per i file di Mojang, non e' un parser JSON general-purpose
 * a prova di ogni caso limite.
 */
public final class MinimalJson {

    private final String src;
    private int pos;

    private MinimalJson(String src) {
        this.src = src;
        this.pos = 0;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String json) {
        MinimalJson p = new MinimalJson(json);
        Object result = p.parseValue();
        if (!(result instanceof Map)) {
            throw new IllegalArgumentException("Il JSON di livello superiore non e' un oggetto");
        }
        return (Map<String, Object>) result;
    }

    private Object parseValue() {
        char c = peek();
        switch (c) {
            case '{': return parseObjectInternal();
            case '[': return parseArray();
            case '"': return parseString();
            case 't': expectLiteral("true"); return Boolean.TRUE;
            case 'f': expectLiteral("false"); return Boolean.FALSE;
            case 'n': expectLiteral("null"); return null;
            default: return parseNumber();
        }
    }

    private Map<String, Object> parseObjectInternal() {
        Map<String, Object> map = new LinkedHashMap<>();
        expectChar('{');
        if (peek() == '}') {
            pos++;
            return map;
        }
        while (true) {
            skipWhitespace();
            String key = parseString();
            skipWhitespace();
            expectChar(':');
            Object value = parseValue();
            map.put(key, value);
            skipWhitespace();
            char c = nextRaw();
            if (c == '}') break;
            if (c != ',') throw new IllegalArgumentException("Atteso ',' o '}' a pos " + pos);
        }
        return map;
    }

    private List<Object> parseArray() {
        List<Object> list = new ArrayList<>();
        expectChar('[');
        if (peek() == ']') {
            pos++;
            return list;
        }
        while (true) {
            Object value = parseValue();
            list.add(value);
            skipWhitespace();
            char c = nextRaw();
            if (c == ']') break;
            if (c != ',') throw new IllegalArgumentException("Atteso ',' o ']' a pos " + pos);
        }
        return list;
    }

    private String parseString() {
        expectChar('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            // Dentro una stringa gli spazi sono contenuto: NON vanno saltati
            // (nextRaw() li salterebbe e "Fabric API" diventerebbe "FabricAPI").
            char c = nextInString();
            if (c == '"') break;
            if (c == '\\') {
                char esc = nextInString();
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        String hex = src.substring(pos, pos + 4);
                        pos += 4;
                        sb.append((char) Integer.parseInt(hex, 16));
                        break;
                    default:
                        throw new IllegalArgumentException("Escape sconosciuto: \\" + esc);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private Object parseNumber() {
        int start = pos;
        if (src.charAt(pos) == '-') pos++;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (Character.isDigit(c) || c == '.' || c == 'e' || c == 'E'
                    || ((c == '+' || c == '-') && pos > start && (src.charAt(pos - 1) == 'e' || src.charAt(pos - 1) == 'E'))) {
                pos++;
            } else {
                break;
            }
        }
        String numStr = src.substring(start, pos);
        if (numStr.contains(".") || numStr.contains("e") || numStr.contains("E")) {
            return Double.parseDouble(numStr);
        }
        return Long.parseLong(numStr);
    }

    private void expectLiteral(String literal) {
        if (!src.startsWith(literal, pos)) {
            throw new IllegalArgumentException("Atteso \"" + literal + "\" a pos " + pos);
        }
        pos += literal.length();
    }

    private void expectChar(char expected) {
        char c = nextRaw();
        if (c != expected) {
            throw new IllegalArgumentException("Atteso '" + expected + "' ma trovato '" + c + "' a pos " + (pos - 1));
        }
    }

    /** Ritorna il prossimo carattere significativo senza consumarlo. */
    private char peek() {
        skipWhitespace();
        if (pos >= src.length()) throw new IllegalArgumentException("Fine JSON inattesa");
        return src.charAt(pos);
    }

    /** Consuma e ritorna il prossimo carattere, saltando prima gli spazi. */
    private char nextRaw() {
        skipWhitespace();
        if (pos >= src.length()) throw new IllegalArgumentException("Fine JSON inattesa");
        return src.charAt(pos++);
    }

    /** Come nextRaw() ma senza saltare gli spazi: per leggere il contenuto di una stringa. */
    private char nextInString() {
        if (pos >= src.length()) throw new IllegalArgumentException("Fine JSON inattesa");
        return src.charAt(pos++);
    }

    private void skipWhitespace() {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
    }

    // ================= HELPER DI ACCESSO =================
    // Usati per navigare la struttura risultante (Map/List/String/Number)
    // senza dover fare cast manuali sparsi in giro nel codice chiamante.

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object o) {
        return o instanceof List ? (List<Object>) o : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : Collections.emptyMap();
    }

    public static String asString(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
