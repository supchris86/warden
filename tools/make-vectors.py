# Independent reference for Warden's tests: builds a Bitwarden-style account and vault with Python's
# hashlib / cryptography / argon2-cffi, so the Kotlin code is checked against a separate implementation.
import hashlib, hmac, os, json, base64
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives import padding, hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa, padding as apad
from argon2.low_level import hash_secret_raw, Type

b64 = lambda b: base64.b64encode(b).decode()
def hkdf_expand(prk, info, n=32): return hmac.new(prk, info + b"\x01", hashlib.sha256).digest()[:n]
def enc2(plain, key):
    ek, mk = key[:32], key[32:]
    iv = bytes(range(16)) if False else os.urandom(16)
    p = padding.PKCS7(128).padder(); data = p.update(plain) + p.finalize()
    e = Cipher(algorithms.AES(ek), modes.CBC(iv)).encryptor(); ct = e.update(data) + e.finalize()
    mac = hmac.new(mk, iv + ct, hashlib.sha256).digest()
    return "2.%s|%s|%s" % (b64(iv), b64(ct), b64(mac))
def s(x, key): return enc2(x.encode(), key)

email, password = "Chris@Example.com", "correct horse battery staple ü"
out = {"email": email, "password": password}
# PBKDF2 account
mk = hashlib.pbkdf2_hmac("sha256", password.encode(), email.lower().encode(), 600000, 32)
out["pbkdf2"] = {"iterations": 600000, "masterKey": b64(mk),
  "hash": b64(hashlib.pbkdf2_hmac("sha256", mk, password.encode(), 1, 32)),
  "encKey": b64(hkdf_expand(mk, b"enc")), "macKey": b64(hkdf_expand(mk, b"mac"))}
# Argon2id account
amk = hash_secret_raw(password.encode(), hashlib.sha256(email.lower().encode()).digest(), time_cost=3, memory_cost=64*1024, parallelism=4, hash_len=32, type=Type.ID)
out["argon2"] = {"iterations": 3, "memory": 64, "parallelism": 4, "masterKey": b64(amk)}
stretched = hkdf_expand(mk, b"enc") + hkdf_expand(mk, b"mac")
user = os.urandom(64)
out["protectedUserKey"] = enc2(user, stretched)
out["userKey"] = b64(user)
# RSA key pair + organization key
priv = rsa.generate_private_key(public_exponent=65537, key_size=2048)
der = priv.private_bytes(serialization.Encoding.DER, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
org = os.urandom(64)
orgkey = "4." + b64(priv.public_key().encrypt(org, apad.OAEP(mgf=apad.MGF1(hashes.SHA1()), algorithm=hashes.SHA1(), label=None)))
item = os.urandom(64)
sync = {"Profile": {"Email": email.lower(), "Name": "Chris", "Key": out["protectedUserKey"], "PrivateKey": enc2(der, user),
         "Organizations": [{"Id": "org1", "Name": "Family", "Key": orgkey}]},
  "Folders": [{"Id": "f1", "Name": s("Banking", user)}],
  "Ciphers": [
    {"Id": "c1", "Type": 1, "FolderId": "f1", "OrganizationId": None, "Favorite": True, "Reprompt": 0, "Key": None,
     "Name": s("Bank", user), "Notes": s("Line one\nline two", user),
     "Login": {"Username": s("chris", user), "Password": s("p@ss", user), "Totp": s("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP", user),
               "Uris": [{"Uri": s("https://www.bank.example/login", user), "Match": None}], "Fido2Credentials": []},
     "Fields": [{"Name": s("PIN", user), "Value": s("1234", user), "Type": 1}],
     "PasswordHistory": [{"Password": s("old", user), "LastUsedDate": "2026-01-01T00:00:00Z"}], "Attachments": None, "DeletedDate": None},
    {"Id": "c2", "Type": 3, "OrganizationId": "org1", "Key": enc2(item, org), "Name": enc2(b"Family card", item),
     "Card": {"CardholderName": enc2(b"C Williams", item), "Brand": enc2(b"Visa", item), "Number": enc2(b"4111111111111111", item),
              "ExpMonth": enc2(b"12", item), "ExpYear": enc2(b"2030", item), "Code": enc2(b"123", item)}},
    {"Id": "c3", "Type": 2, "Name": s("Broken note", user), "Notes": "2.AAAAAAAAAAAAAAAAAAAAAA==|AAAAAAAAAAAAAAAAAAAAAA==|" + b64(b"\0"*32), "SecureNote": {"Type": 0}},
  ]}
out["sync"] = sync
json.dump(out, open("vectors.json", "w"), indent=1)
print("ok", len(json.dumps(out)))
