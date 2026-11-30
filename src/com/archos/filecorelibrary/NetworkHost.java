// Copyright 2026 Courville Software
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.archos.filecorelibrary;

import android.net.Uri;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Host and authority handling shared by every network share type.
 *
 * Hosts are kept bare (no brackets) in UI fields, preferences, socket APIs and
 * comparisons; IPv6 literals are bracketed only inside URI strings. Authorities
 * are parsed here instead of with {@link Uri#getHost()} / {@link Uri#getPort()}
 * because Android 6 splits the authority at the first colon, which truncates
 * IPv6 literals.
 */
public final class NetworkHost {

    private NetworkHost() { }

    // FQDN: labels of a-z, 0-9 and '-', 1 to 63 chars, not starting or ending with '-',
    // alphabetic TLD; 255 chars max.
    private static final Pattern FQDN_PATTERN =
            Pattern.compile("^(?=.{1,255}$)((?!-)[A-Za-z0-9-]{1,63}(?<!-)\\.)+[A-Za-z]{2,63}$");
    // Single-label name resolved by local DNS or mDNS, same label rules as FQDN_PATTERN. Not
    // limited to the 15 chars of a NetBIOS name: servers of every protocol, SMB included, can be
    // reached through DNS.
    private static final Pattern SINGLE_LABEL_PATTERN = Pattern.compile("^(?!-)[A-Za-z0-9-]{1,63}(?<!-)$");
    // NetBIOS server name: single label, 15 chars max, also accepted with a leading or trailing '-'.
    private static final Pattern SMB_SERVER_PATTERN = Pattern.compile("^[A-Za-z0-9-]{1,15}$");

    /** Result of an authority parse: user info (encoded, may be null), bare host and port (-1 if absent). */
    public static final class HostPort {
        public final String userInfo;
        public final String host;
        public final int port;

        HostPort(String userInfo, String host, int port) {
            this.userInfo = userInfo;
            this.host = host;
            this.port = port;
        }
    }

    // ---------------------------------------------------------------- validation

    public static boolean isValid(String host) {
        if (host == null) return false;
        host = host.trim();
        if (host.isEmpty()) return false;
        if (host.startsWith("[") || host.endsWith("]")) return canonicalIPv6(stripBrackets(host)) != null;
        return canonicalIPv6(host) != null || isIPv4(host)
                || FQDN_PATTERN.matcher(host).matches() || SINGLE_LABEL_PATTERN.matcher(host).matches()
                || SMB_SERVER_PATTERN.matcher(host).matches();
    }

    /**
     * True for an IPv6 address with a zone ID ("fe80::1%wlan0", "[fe80::1%25wlan0]"), which
     * isValid() rejects: it lets the UI explain why instead of reporting a malformed host.
     */
    public static boolean isScopedIPv6(String host) {
        if (host == null) return false;
        String bare = stripBrackets(host.trim());
        int zone = bare.indexOf('%');
        return zone > 0 && zone < bare.length() - 1 && canonicalIPv6(bare.substring(0, zone)) != null;
    }

    /** True when the authority of a URI string holds a bracketed IPv6 address with a zone ID. */
    public static boolean isScopedIPv6Uri(String uriString) {
        if (uriString == null) return false;
        int[] span = authoritySpan(uriString.trim());
        if (span == null) return false;
        String authority = uriString.trim().substring(span[0], span[1]);
        int open = authority.indexOf('[', authority.lastIndexOf('@') + 1);
        int close = authority.indexOf(']', open + 1);
        return open >= 0 && close > open && isScopedIPv6(authority.substring(open, close + 1));
    }

    public static boolean isIPv6(String host) {
        return host != null && canonicalIPv6(stripBrackets(host.trim())) != null;
    }

    public static boolean isIPv4(String host) {
        return parseIPv4(host) != null;
    }

    // ---------------------------------------------------------------- normalization

    /** Bare host: brackets stripped, IPv6 in RFC 5952 form, anything else trimmed and unchanged. */
    public static String normalize(String host) {
        if (host == null) return null;
        String bare = stripBrackets(host.trim());
        String v6 = canonicalIPv6(bare);
        return v6 != null ? v6 : bare;
    }

    /** Host as it appears in a URI authority: bracketed if IPv6. */
    public static String forUri(String host) {
        String bare = normalize(host);
        if (bare == null) return null;
        return canonicalIPv6(bare) != null ? "[" + bare + "]" : bare;
    }

    public static boolean sameHost(String a, String b) {
        if (a == null || b == null) return a == b;
        return normalize(a).equalsIgnoreCase(normalize(b));
    }

    /** Default port of a network scheme, -1 if unknown. */
    public static int defaultPort(String scheme) {
        if (scheme == null) return -1;
        switch (scheme.toLowerCase(Locale.ROOT)) {
            case "smb": case "smbj": return 445;
            case "ftp": case "ftps": return 21;
            case "sftp": case "sshj": return 22;
            case "webdav": case "http": return 80;
            case "webdavs": case "https": return 443;
            default: return -1;
        }
    }

    public static int effectivePort(String scheme, int port) {
        return port != -1 ? port : defaultPort(scheme);
    }

    // ---------------------------------------------------------------- building

    /** The only way to assemble a network URI from its parts. */
    public static String buildUri(String scheme, String host, int port, String path) {
        StringBuilder sb = new StringBuilder();
        sb.append(scheme).append("://");
        if (host != null && !host.trim().isEmpty()) sb.append(forUri(host));
        if (port != -1) sb.append(':').append(port);
        if (path == null || path.isEmpty()) sb.append('/');
        else {
            if (!path.startsWith("/")) sb.append('/');
            sb.append(path);
        }
        return sb.toString();
    }

    /**
     * Rewrites a user supplied URI with a canonical authority (IPv6 bracketed and
     * RFC 5952, legacy encoded port separator decoded). Returns the input when it
     * has no parsable authority.
     */
    public static String canonicalUri(String uriString) {
        if (uriString == null) return null;
        int[] span = authoritySpan(uriString);
        if (span == null) return uriString;
        HostPort hp = parseAuthority(uriString.substring(span[0], span[1]));
        if (hp == null || hp.host.isEmpty()) return uriString;
        return uriString.substring(0, span[0]) + authority(hp.userInfo, hp.host, hp.port)
                + uriString.substring(span[1]);
    }

    /**
     * Key used to compare credential URIs: lowercase scheme, canonical host,
     * effective port and path; user info dropped. Null if the URI has no
     * parsable host (e.g. a legacy unbracketed IPv6 key).
     */
    public static String comparableKey(String uriString) {
        if (uriString == null) return null;
        int[] span = authoritySpan(uriString);
        if (span == null) return null;
        HostPort hp = parseAuthority(uriString.substring(span[0], span[1]));
        if (hp == null || hp.host.isEmpty()) return null;
        String scheme = uriString.substring(0, span[0] - 3).toLowerCase(Locale.ROOT);
        // credential URIs carry no query or fragment: '?' and '#' are literal folder characters
        String rest = uriString.substring(span[1]);
        int port = effectivePort(scheme, hp.port);
        return scheme + "://" + forUri(hp.host).toLowerCase(Locale.ROOT) + (port != -1 ? ":" + port : "")
                + canonicalPath(rest);
    }

    /**
     * {@link #comparableKey(String)} without its trailing '/': "/Movies/" and "/Movies" designate
     * the same folder. Null if the URI has no parsable host.
     */
    public static String folderKey(String uriString) {
        String key = comparableKey(uriString);
        if (key != null && key.endsWith("/")) key = key.substring(0, key.length() - 1);
        return key;
    }

    /**
     * Replaces the host of {@code uriString} by {@code to} when it designates the
     * same host as {@code from}. Literal and restricted to the authority, unlike
     * {@link String#replaceFirst(String, String)}.
     */
    public static String replaceHost(String uriString, String from, String to) {
        if (uriString == null || from == null || to == null) return uriString;
        int[] span = authoritySpan(uriString);
        if (span == null) return uriString;
        HostPort hp = parseAuthority(uriString.substring(span[0], span[1]));
        if (hp == null || !sameHost(hp.host, from)) return uriString;
        return uriString.substring(0, span[0]) + authority(hp.userInfo, to, hp.port)
                + uriString.substring(span[1]);
    }

    /** Replaces a leading host segment of a name such as {@code "10.0.0.1/"} or {@code "[::1]/"}. */
    public static String replaceLeadingHost(String name, String from, String to) {
        if (name == null || from == null || to == null || from.isEmpty()) return name;
        String bracketed = forUri(from);
        for (String spelling : bracketed.equals(from) ? new String[]{from} : new String[]{from, bracketed}) {
            if (name.equals(spelling)) return to;
            if (name.startsWith(spelling + "/")) return to + name.substring(spelling.length());
        }
        return name;
    }

    // ---------------------------------------------------------------- parsing

    public static HostPort parse(Uri uri) {
        if (uri == null) return null;
        return parseAuthority(uri.getEncodedAuthority());
    }

    /** Bare canonical host of a URI; falls back to {@link Uri#getHost()} when unparsable. */
    public static String host(Uri uri) {
        if (uri == null) return null;
        HostPort hp = parse(uri);
        return hp != null ? hp.host : uri.getHost();
    }

    /** Host of a URI in authority form (IPv6 bracketed). */
    public static String uriHost(Uri uri) {
        String host = host(uri);
        return host != null ? forUri(host) : null;
    }

    /** Port of a URI (-1 if absent); falls back to {@link Uri#getPort()} when unparsable. */
    public static int port(Uri uri) {
        if (uri == null) return -1;
        HostPort hp = parse(uri);
        return hp != null ? hp.port : uri.getPort();
    }

    /**
     * Parses an encoded authority {@code [userinfo@]host[:port]}. Returns null for
     * an empty authority, a malformed bracketed literal, a bad port, or an
     * unbracketed host with several colons (ambiguous IPv6).
     */
    public static HostPort parseAuthority(String authority) {
        if (authority == null || authority.isEmpty()) return null;
        int at = authority.lastIndexOf('@');
        String userInfo = at >= 0 ? authority.substring(0, at) : null;
        String hostPort = decodeHostPort(authority.substring(at + 1));
        if (hostPort == null) return null;
        String host;
        String portString;
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            if (close < 0) return null;
            host = canonicalIPv6(hostPort.substring(1, close));
            if (host == null) return null;
            String rest = hostPort.substring(close + 1);
            if (rest.isEmpty()) portString = null;
            else if (rest.startsWith(":")) portString = rest.substring(1);
            else return null;
        } else {
            int colon = hostPort.indexOf(':');
            if (colon >= 0 && hostPort.indexOf(':', colon + 1) >= 0) return null;
            host = colon >= 0 ? hostPort.substring(0, colon) : hostPort;
            portString = colon >= 0 ? hostPort.substring(colon + 1) : null;
        }
        int port = -1;
        if (portString != null && !portString.isEmpty()) {
            if (portString.length() > 5 || !isDigits(portString)) return null;
            port = Integer.parseInt(portString);
            if (port > 65535) return null;
        }
        return new HostPort(userInfo, host, port);
    }

    // ---------------------------------------------------------------- IPv6

    /**
     * Parses any RFC 4291 text form and returns the RFC 5952 canonical form,
     * or null if invalid. Zone IDs are rejected.
     */
    public static String canonicalIPv6(String s) {
        if (s == null || s.isEmpty() || s.indexOf(':') < 0 || s.indexOf('%') >= 0) return null;
        int[] groups = new int[8];
        int dc = s.indexOf("::");
        if (dc >= 0 && s.indexOf("::", dc + 1) >= 0) return null;
        if (dc < 0) {
            if (parseGroups(s, groups, 0, true) != 8) return null;
        } else {
            String head = s.substring(0, dc);
            String tail = s.substring(dc + 2);
            int[] tailGroups = new int[8];
            int h = head.isEmpty() ? 0 : parseGroups(head, groups, 0, false);
            int t = tail.isEmpty() ? 0 : parseGroups(tail, tailGroups, 0, true);
            if (h < 0 || t < 0 || h + t > 7) return null;
            System.arraycopy(tailGroups, 0, groups, 8 - t, t);
        }
        return formatIPv6(groups);
    }

    // Returns the number of 16-bit groups written, or -1 on error.
    private static int parseGroups(String part, int[] out, int offset, boolean allowIPv4) {
        String[] tokens = part.split(":", -1);
        int n = offset;
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (allowIPv4 && i == tokens.length - 1 && token.indexOf('.') >= 0) {
                int[] v4 = parseIPv4(token);
                if (v4 == null || n + 2 > 8) return -1;
                out[n++] = (v4[0] << 8) | v4[1];
                out[n++] = (v4[2] << 8) | v4[3];
                continue;
            }
            if (token.isEmpty() || token.length() > 4 || n >= 8) return -1;
            int value = 0;
            for (int j = 0; j < token.length(); j++) {
                int d = hexDigit(token.charAt(j));
                if (d < 0) return -1;
                value = (value << 4) | d;
            }
            out[n++] = value;
        }
        return n - offset;
    }

    private static String formatIPv6(int[] g) {
        // IPv4-mapped addresses keep the dotted quad (RFC 5952 section 5).
        if (g[0] == 0 && g[1] == 0 && g[2] == 0 && g[3] == 0 && g[4] == 0 && g[5] == 0xffff) {
            return "::ffff:" + (g[6] >> 8) + "." + (g[6] & 0xff) + "." + (g[7] >> 8) + "." + (g[7] & 0xff);
        }
        // Longest run of at least two zero groups, first one on ties.
        int bestStart = -1, bestLen = 0;
        for (int i = 0; i < 8; ) {
            if (g[i] != 0) { i++; continue; }
            int j = i;
            while (j < 8 && g[j] == 0) j++;
            if (j - i > bestLen && j - i >= 2) { bestStart = i; bestLen = j - i; }
            i = j;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                sb.append("::");
                i += bestLen - 1;
                continue;
            }
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ':') sb.append(':');
            sb.append(Integer.toHexString(g[i]));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- helpers

    private static int[] parseIPv4(String s) {
        if (s == null) return null;
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) return null;
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            String p = parts[i];
            // no leading zeros: some resolvers read them as octal
            if (p.isEmpty() || p.length() > 3 || !isDigits(p) || (p.length() > 1 && p.charAt(0) == '0')) return null;
            out[i] = Integer.parseInt(p);
            if (out[i] > 255) return null;
        }
        return out;
    }

    private static boolean isDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static String stripBrackets(String host) {
        if (host.length() >= 2 && host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static String authority(String userInfo, String host, int port) {
        return (userInfo != null ? userInfo + "@" : "") + forUri(host) + (port != -1 ? ":" + port : "");
    }

    // [start, end) of the authority in scheme://authority/..., or null.
    private static int[] authoritySpan(String uriString) {
        int sep = uriString.indexOf("://");
        if (sep <= 0) return null;
        int start = sep + 3;
        int end = uriString.length();
        for (int i = start; i < uriString.length(); i++) {
            char c = uriString.charAt(i);
            if (c == '/' || c == '?' || c == '#') { end = i; break; }
        }
        return new int[] { start, end };
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    // Host and port only need the legacy escapes Uri.Builder.authority() produced for
    // ':' and brackets. Any other escape is rejected so that decoding can never
    // introduce a '/', '@', '?' or '#' delimiter into a rewritten authority.
    private static String decodeHostPort(String s) {
        if (s.indexOf('%') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '%') {
                sb.append(c);
                continue;
            }
            if (i + 2 >= s.length()) return null;
            String escape = s.substring(i + 1, i + 3).toUpperCase(Locale.ROOT);
            switch (escape) {
                case "3A": sb.append(':'); break;
                case "5B": sb.append('['); break;
                case "5D": sb.append(']'); break;
                default: return null;
            }
            i += 2;
        }
        return sb.toString();
    }

    /**
     * Path in a spelling-independent form: every segment percent-decoded as UTF-8,
     * then only '%' and '/' re-escaped, so "/My Movies/" and "/My%20Movies/" are
     * equal while an encoded "%2F" stays distinct from a folder boundary.
     */
    static String canonicalPath(String path) {
        if (path == null || path.isEmpty()) return "/";
        String[] segments = path.split("/", -1);
        StringBuilder sb = new StringBuilder(path.length());
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) sb.append('/');
            String decoded = percentDecodeUtf8(segments[i]);
            if (decoded == null) decoded = segments[i];
            sb.append(decoded.replace("%", "%25").replace("/", "%2F"));
        }
        return sb.toString();
    }

    private static String percentDecodeUtf8(String s) {
        if (s.indexOf('%') < 0) return s;
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%') {
                if (i + 2 >= s.length()) return null;
                int hi = hexDigit(s.charAt(i + 1));
                int lo = hexDigit(s.charAt(i + 2));
                if (hi < 0 || lo < 0) return null;
                bytes.write((hi << 4) | lo);
                i += 2;
            } else {
                // literal run up to the next escape, encoded whole so surrogate pairs stay intact
                int end = s.indexOf('%', i);
                if (end < 0) end = s.length();
                byte[] b = s.substring(i, end).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                bytes.write(b, 0, b.length);
                i = end - 1;
            }
        }
        return new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }
}
