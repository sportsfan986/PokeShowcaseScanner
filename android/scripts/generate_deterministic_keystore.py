#!/usr/bin/env python3
"""
Deterministic RSA-2048 + X.509 PKCS12 keystore generator for PokeScale Android APK builds.

Why this exists:
- Exporting from AI Studio to GitHub often creates a brand-new GitHub repository, which changes
  `github.repository_id` and resets `github.run_number` to 1.
- By deriving the RSA-2048 keypair and X.509 certificate deterministically from the normalized
  `SIGNING_SEED` (seeded from `github.repository_owner`, i.e. the user's GitHub username, or
  `POKE_SIGNING_SEED`), EVERY repository and EVERY workflow run under the user's GitHub account
  signs `PokeScale.apk` with the exact same certificate so Android installs updates in-place
  without ever uninstalling.
"""

import base64
import hashlib
import os
import subprocess
import sys
import tempfile


def is_probable_prime(n: int) -> bool:
    small_primes = (3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47, 53)
    for sp in small_primes:
        if n % sp == 0:
            return n == sp
    d, r = n - 1, 0
    while d % 2 == 0:
        d //= 2
        r += 1
    for a in (2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37):
        x = pow(a, d, n)
        if x == 1 or x == n - 1:
            continue
        for _ in range(r - 1):
            x = pow(x, 2, n)
            if x == n - 1:
                break
        else:
            return False
    return True


def derive_prime(seed: bytes, label: bytes) -> int:
    counter = 0
    while True:
        buf = bytearray()
        blk = 0
        while len(buf) < 128:
            buf.extend(
                hashlib.sha512(seed + b"|" + label + f"|{counter}|{blk}".encode()).digest()
            )
            blk += 1
        buf = buf[:128]
        buf[0] |= 0xC0
        buf[-1] |= 0x01
        cand = int.from_bytes(buf, "big")
        if (cand - 1) % 65537 != 0 and is_probable_prime(cand):
            return cand
        counter += 1


def der_len(length: int) -> bytes:
    if length < 0x80:
        return bytes([length])
    raw = length.to_bytes((length.bit_length() + 7) // 8, "big")
    return bytes([0x80 | len(raw)]) + raw


def der_tlv(tag: int, body: bytes) -> bytes:
    return bytes([tag]) + der_len(len(body)) + body


def der_int(val: int) -> bytes:
    if val == 0:
        return der_tlv(0x02, b"\x00")
    raw = val.to_bytes((val.bit_length() + 7) // 8, "big")
    if raw[0] & 0x80:
        raw = b"\x00" + raw
    return der_tlv(0x02, raw)


def der_seq(*items: bytes) -> bytes:
    return der_tlv(0x30, b"".join(items))


def der_oid(oid: str) -> bytes:
    parts = [int(x) for x in oid.split(".")]
    out = bytearray([40 * parts[0] + parts[1]])
    for part in parts[2:]:
        stack = [part & 0x7F]
        part >>= 7
        while part:
            stack.append(0x80 | (part & 0x7F))
            part >>= 7
        out.extend(reversed(stack))
    return der_tlv(0x06, bytes(out))


def der_octet_string(data: bytes) -> bytes:
    return der_tlv(0x04, data)


def to_pem(label: str, der_bytes: bytes) -> bytes:
    b64 = base64.encodebytes(der_bytes).replace(b"\n", b"")
    lines = [b64[i : i + 64] for i in range(0, len(b64), 64)]
    return (
        f"-----BEGIN {label}-----\n".encode()
        + b"\n".join(lines)
        + f"\n-----END {label}-----\n".encode()
    )


def main() -> None:
    out_path = sys.argv[1] if len(sys.argv) > 1 else "android/app/pokescale-release.keystore"
    raw_seed = (os.environ.get("SIGNING_SEED") or "").strip().lower()
    if not raw_seed:
        repo_owner = (os.environ.get("GITHUB_REPOSITORY_OWNER") or "sportsfan986").strip().lower()
        raw_seed = f"pokescale-owner-{repo_owner}"
    store_pass = os.environ.get("POKE_KEYSTORE_PASSWORD") or "pokescale123"
    alias = os.environ.get("POKE_KEY_ALIAS") or "pokescale"

    seed = raw_seed.encode("utf-8")
    p = derive_prime(seed, b"rsa-p")
    q = derive_prime(seed, b"rsa-q")
    if p == q:
        q = derive_prime(seed, b"rsa-q-alt")
    if p < q:
        p, q = q, p

    n = p * q
    e = 65537
    phi = (p - 1) * (q - 1)
    d = pow(e, -1, phi)
    dp = d % (p - 1)
    dq = d % (q - 1)
    qinv = pow(q, -1, p)

    rsa_priv_der = der_seq(
        der_int(0),
        der_int(n),
        der_int(e),
        der_int(d),
        der_int(p),
        der_int(q),
        der_int(dp),
        der_int(dq),
        der_int(qinv),
    )
    rsa_pub_der = der_seq(der_int(n), der_int(e))
    spki_bitstring_body = b"\x00" + rsa_pub_der
    spki = der_seq(
        der_seq(der_oid("1.2.840.113549.1.1.1"), der_tlv(0x05, b"")),
        der_tlv(0x03, spki_bitstring_body),
    )
    alg_sha256_rsa = der_seq(der_oid("1.2.840.113549.1.1.11"), der_tlv(0x05, b""))
    cn_attr = der_tlv(0x31, der_seq(der_oid("2.5.4.3"), der_tlv(0x0C, b"PokeScale Release")))
    org_attr = der_tlv(0x31, der_seq(der_oid("2.5.4.10"), der_tlv(0x0C, b"PokeScale")))
    name = der_seq(cn_attr, org_attr)

    # RFC 5280 UTCTime (valid 2025-01-01 through 2049-12-31, >25 years for Android PackageManager)
    validity = der_seq(
        der_tlv(0x17, b"250101000000Z"),
        der_tlv(0x17, b"491231235959Z"),
    )
    serial = int.from_bytes(hashlib.sha256(seed + b"|serial").digest()[:15], "big") | 1

    # Standard X.509 v3 extensions: BasicConstraints(cA=FALSE) + SubjectKeyIdentifier
    ski_digest = hashlib.sha1(rsa_pub_der).digest()
    ext_basic_constraints = der_seq(
        der_oid("2.5.29.19"),
        der_octet_string(der_seq()),
    )
    ext_ski = der_seq(
        der_oid("2.5.29.14"),
        der_octet_string(der_octet_string(ski_digest)),
    )
    extensions = der_tlv(0xA3, der_seq(ext_basic_constraints, ext_ski))

    tbs = der_seq(
        der_tlv(0xA0, der_int(2)),
        der_int(serial),
        alg_sha256_rsa,
        name,
        validity,
        name,
        spki,
        extensions,
    )
    digest_info = (
        bytes.fromhex("3031300d060960864801650304020105000420")
        + hashlib.sha256(tbs).digest()
    )
    k_len = (n.bit_length() + 7) // 8
    em = b"\x00\x01" + (b"\xff" * (k_len - len(digest_info) - 3)) + b"\x00" + digest_info
    sig = pow(int.from_bytes(em, "big"), d, n).to_bytes(k_len, "big")
    cert_der = der_seq(tbs, alg_sha256_rsa, der_tlv(0x03, b"\x00" + sig))

    cert_sha256 = hashlib.sha256(cert_der).hexdigest().upper()
    short_fp = ":".join(cert_sha256[i : i + 2] for i in range(0, 16, 2))

    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        key_path = os.path.join(tmp, "key.pem")
        cert_path = os.path.join(tmp, "cert.pem")
        with open(key_path, "wb") as f:
            f.write(to_pem("RSA PRIVATE KEY", rsa_priv_der))
        with open(cert_path, "wb") as f:
            f.write(to_pem("CERTIFICATE", cert_der))
        # Use PBE-SHA1-3DES + HMAC-SHA1 so JDK 8/11/17/21 keytool, BouncyCastle, and Android
        # Gradle Plugin apksigner all read the PKCS12 keystore across OpenSSL 1.1 and OpenSSL 3.x.
        subprocess.run(
            [
                "openssl",
                "pkcs12",
                "-export",
                "-keypbe",
                "PBE-SHA1-3DES",
                "-certpbe",
                "PBE-SHA1-3DES",
                "-macalg",
                "sha1",
                "-in",
                cert_path,
                "-inkey",
                key_path,
                "-out",
                out_path,
                "-name",
                alias,
                "-passout",
                f"pass:{store_pass}",
            ],
            check=True,
        )
    print(f"Generated deterministic PKCS12 keystore at {out_path} (Cert SHA-256 prefix: {short_fp})")


if __name__ == "__main__":
    main()
