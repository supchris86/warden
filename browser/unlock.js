// Unlocking without the master password, as Warden for Android does: a PIN (Argon2id; five wrong tries removes it) and
// Windows Hello / Touch ID through WebAuthn's PRF extension (the authenticator gives a secret only after your
// fingerprint, face or device PIN, and that secret opens the vault key). Both keep the key wrapped on this computer.
import * as bw from './bw.js';
import { argon2id } from './argon2.js';

const local = globalThis.chrome?.storage?.local;
const te = new TextEncoder();
export const MAX_PIN_TRIES = 5;

// --- PIN ---------------------------------------------------------------------------------------------------------------

async function pinKey(pin, salt) {
  const k = await argon2id(te.encode(pin), salt, { iterations: 3, memory: 64 * 1024, parallelism: 1, length: 32 });
  return bw.stretch(k);
}
export const hasPin = async (a) => !!(await local.get(`${a.id}:pin`))[`${a.id}:pin`];
export async function setPin(a, userKey, pin) {
  if (!/^\d{4,12}$/.test(pin)) throw new Error('Use 4 to 12 digits');
  const salt = crypto.getRandomValues(new Uint8Array(16));
  const wrapped = await bw.encrypt(bw.b64(userKey), await pinKey(pin, salt));
  await local.set({ [`${a.id}:pin`]: { salt: bw.b64(salt), wrapped, tries: 0 } });
}
export const removePin = (a) => local.remove(`${a.id}:pin`);
/** The vault key for this PIN. A wrong one counts; the fifth removes the PIN (the master password still works). */
export async function unlockWithPin(a, pin) {
  const k = `${a.id}:pin`, { [k]: p } = await local.get(k);
  if (!p) throw new Error('No PIN is set for this vault');
  try {
    const text = new TextDecoder().decode(await bw.decrypt(p.wrapped, await pinKey(pin, bw.unb64(p.salt))));
    await local.set({ [k]: { ...p, tries: 0 } });
    return bw.unb64(text);
  } catch {
    const tries = (p.tries || 0) + 1;
    if (tries >= MAX_PIN_TRIES) { await local.remove(k); throw new Error('Wrong PIN five times: the PIN is removed. Unlock with your master password'); }
    await local.set({ [k]: { ...p, tries } });
    throw new Error(`Wrong PIN (${MAX_PIN_TRIES - tries} ${MAX_PIN_TRIES - tries === 1 ? 'try' : 'tries'} left)`);
  }
}

// --- Windows Hello / Touch ID (WebAuthn PRF) ------------------------------------------------------------------------------

export const bioSupported = () => !!globalThis.PublicKeyCredential;
export const hasBio = async (a) => !!(await local.get(`${a.id}:bio`))[`${a.id}:bio`];
async function prfKey(secret) {
  const k = await crypto.subtle.importKey('raw', secret, 'HKDF', false, ['deriveBits']);
  return new Uint8Array(await crypto.subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: te.encode('warden-unlock'), info: te.encode('vault key') }, k, 512));
}
async function prfGet(credId, salt) {
  const cred = await navigator.credentials.get({ publicKey: {
    challenge: crypto.getRandomValues(new Uint8Array(32)), timeout: 60000, userVerification: 'required',
    allowCredentials: [{ type: 'public-key', id: credId }], extensions: { prf: { eval: { first: salt } } } } });
  const r = cred?.getClientExtensionResults?.().prf?.results?.first;
  if (!r) throw new Error('This browser or authenticator can\'t unlock Warden this way');
  return new Uint8Array(r);
}
/** Sets up unlocking with the computer's own sign-in (Windows Hello, Touch ID) for this vault. */
export async function setBio(a, userKey) {
  if (!bioSupported()) throw new Error('This browser has no WebAuthn');
  const salt = crypto.getRandomValues(new Uint8Array(32));
  const cred = await navigator.credentials.create({ publicKey: {
    rp: { name: 'Warden' }, user: { id: te.encode(a.id), name: a.email, displayName: `Warden: ${a.email}` },
    challenge: crypto.getRandomValues(new Uint8Array(32)), pubKeyCredParams: [{ type: 'public-key', alg: -7 }, { type: 'public-key', alg: -257 }],
    authenticatorSelection: { authenticatorAttachment: 'platform', userVerification: 'required', residentKey: 'discouraged' },
    timeout: 60000, extensions: { prf: { eval: { first: salt } } } } });
  const ext = cred.getClientExtensionResults?.().prf;
  if (!ext?.enabled && !ext?.results) throw new Error('Your computer\'s sign-in doesn\'t support unlocking Warden (it needs the PRF extension: Windows 11 with Windows Hello, or a Mac with Touch ID)');
  const credId = new Uint8Array(cred.rawId);
  const secret = ext.results?.first ? new Uint8Array(ext.results.first) : await prfGet(credId, salt);
  const wrapped = await bw.encrypt(bw.b64(userKey), await prfKey(secret));
  await local.set({ [`${a.id}:bio`]: { credId: bw.b64(credId), salt: bw.b64(salt), wrapped } });
}
export const removeBio = (a) => local.remove(`${a.id}:bio`);
export async function unlockWithBio(a) {
  const k = `${a.id}:bio`, { [k]: b } = await local.get(k);
  if (!b) throw new Error('Windows Hello isn\'t set up for this vault');
  const secret = await prfGet(bw.unb64(b.credId), bw.unb64(b.salt));
  const text = new TextDecoder().decode(await bw.decrypt(b.wrapped, await prfKey(secret)));
  return bw.unb64(text);
}
