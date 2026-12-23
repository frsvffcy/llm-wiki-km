package org.km.llmwiki.source;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;

/**
 * 網頁剪藏 SSRF 位址政策（#764）：只有全球可路由的公開位址可連線。
 * loopback／private／link-local／CGNAT／文件範例段／benchmark／保留段／
 * multicast／unspecified 一律封鎖；IPv4-mapped IPv6 以內嵌 IPv4 判定。
 * 同時辨識 URL 主機的數字編碼形狀（十進位整數、0x 十六進位、0 開頭
 * 八進位、混合進位點分），避免以編碼繞過字串層檢查後被解析器還原。
 */
final class PublicAddressPolicy {

    private PublicAddressPolicy() {
    }

    static boolean isPublic(InetAddress address) {
        if (address == null
                || address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            return isPublicIpv4(bytes);
        }
        if (address instanceof Inet6Address) {
            return isPublicIpv6(bytes);
        }
        return false;
    }

    private static boolean isPublicIpv4(byte[] b) {
        int a = b[0] & 0xFF;
        int c = b[1] & 0xFF;
        int d = b[2] & 0xFF;
        if (a == 0) {
            return false; // 0.0.0.0/8 "this host on this network"
        }
        if (a == 100 && c >= 64 && c <= 127) {
            return false; // 100.64.0.0/10 CGNAT shared address space
        }
        if (a == 192 && c == 0 && d == 0) {
            return false; // 192.0.0.0/24 IETF protocol assignments
        }
        if (a == 192 && c == 0 && d == 2) {
            return false; // 192.0.2.0/24 TEST-NET-1
        }
        if (a == 198 && c == 51 && d == 100) {
            return false; // 198.51.100.0/24 TEST-NET-2
        }
        if (a == 203 && c == 0 && d == 113) {
            return false; // 203.0.113.0/24 TEST-NET-3
        }
        if (a == 198 && (c == 18 || c == 19)) {
            return false; // 198.18.0.0/15 benchmarking
        }
        if (a >= 240) {
            return false; // 240.0.0.0/4 reserved（含 255.255.255.255）
        }
        return true;
    }

    private static boolean isPublicIpv6(byte[] b) {
        // IPv4-mapped ::ffff:a.b.c.d 以內嵌 IPv4 判定。
        boolean mapped = true;
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                mapped = false;
                break;
            }
        }
        if (mapped && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
            return isPublicIpv4(new byte[] {b[12], b[13], b[14], b[15]});
        }
        int first = b[0] & 0xFF;
        int second = b[1] & 0xFF;
        if (first == 0x20 && second == 0x01 && (b[2] & 0xFF) == 0x0D && (b[3] & 0xFF) == 0xB8) {
            return false; // 2001:db8::/32 documentation
        }
        if (first == 0x00 && second == 0x64 && (b[2] & 0xFF) == 0xFF && (b[3] & 0xFF) == 0x9B) {
            return false; // 64:ff9b::/96 NAT64 well-known prefix（內嵌 IPv4 不逐一放行）
        }
        if (first == 0x20 && second == 0x02) {
            return false; // 2002::/16 6to4（內嵌 IPv4 不逐一放行）
        }
        // fc00::/7 unique-local、fe80::/10 link-local、ff00::/8 multicast、
        // ::1 loopback 與 :: unspecified 已由 InetAddress 述詞涵蓋；
        // 其餘僅接受全球單播 2000::/3。
        return (first & 0xE0) == 0x20;
    }

    /**
     * 若主機字串是數字編碼的 IPv4（單一整數或點分各段可為十進位／
     * 0x 十六進位／0 開頭八進位，含 inet_aton 的少段形狀），回傳還原
     * 的位址；一般主機名回傳 empty。形狀像數字但超出範圍者回傳
     * empty 由呼叫端以 invalid 處理——見 {@link #looksNumeric(String)}。
     */
    static Optional<InetAddress> parseNumericHost(String host) {
        if (host == null || host.isBlank()) {
            return Optional.empty();
        }
        String[] parts = host.split("\\.", -1);
        if (parts.length > 4) {
            return Optional.empty();
        }
        long[] values = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            Optional<Long> value = parseNumericPart(parts[i]);
            if (value.isEmpty()) {
                return Optional.empty();
            }
            values[i] = value.get();
        }
        // inet_aton 語意：最後一段吸收剩餘位元組。
        long address;
        int last = parts.length - 1;
        for (int i = 0; i < last; i++) {
            if (values[i] > 0xFF) {
                return Optional.empty();
            }
        }
        long lastMax = (1L << (8 * (4 - last))) - 1;
        if (values[last] > lastMax) {
            return Optional.empty();
        }
        address = values[last];
        for (int i = 0; i < last; i++) {
            address |= values[i] << (24 - 8 * i);
        }
        byte[] bytes = {
                (byte) (address >>> 24), (byte) (address >>> 16),
                (byte) (address >>> 8), (byte) address
        };
        try {
            return Optional.of(InetAddress.getByAddress(bytes));
        } catch (UnknownHostException exception) {
            return Optional.empty();
        }
    }

    /** 主機是否呈數字編碼形狀（每段皆為數字進位表示），含超出範圍者。 */
    static boolean looksNumeric(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        for (String part : host.split("\\.", -1)) {
            String lower = part.toLowerCase(Locale.ROOT);
            boolean hex = lower.startsWith("0x") && lower.length() > 2
                    && lower.substring(2).chars().allMatch(c ->
                            Character.isDigit(c) || (c >= 'a' && c <= 'f'));
            boolean decimal = !lower.isEmpty()
                    && lower.chars().allMatch(Character::isDigit);
            if (!hex && !decimal) {
                return false;
            }
        }
        return true;
    }

    private static Optional<Long> parseNumericPart(String part) {
        if (part == null || part.isEmpty()) {
            return Optional.empty();
        }
        String lower = part.toLowerCase(Locale.ROOT);
        try {
            if (lower.startsWith("0x")) {
                if (lower.length() == 2) {
                    return Optional.empty();
                }
                return Optional.of(Long.parseLong(lower.substring(2), 16));
            }
            if (lower.length() > 1 && lower.startsWith("0")) {
                return Optional.of(Long.parseLong(lower, 8));
            }
            if (!lower.chars().allMatch(Character::isDigit)) {
                return Optional.empty();
            }
            return Optional.of(Long.parseLong(lower, 10));
        } catch (NumberFormatException exception) {
            return Optional.empty();
        }
    }
}
