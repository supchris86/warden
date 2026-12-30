// Fill assist: site-specific rules for sign-in pages that ordinary field detection gets wrong or only half right
// (two-step logins, renamed fields, decoy inputs). Built in, so nothing about the pages you visit leaves the browser.
// A rule names the fields by CSS selector; where none of its fields is on the page, Warden's usual detection decides.
// totp: the 2-step code field, filled with the login's code on that page.
export const RULES = {
  'accounts.google.com': { username: '#identifierId', password: 'input[name="Passwd"]', totp: '#totpPin' },
  'login.microsoftonline.com': { username: 'input[name="loginfmt"]', password: 'input[name="passwd"]', totp: 'input[name="otc"]' },
  'login.live.com': { username: 'input[name="loginfmt"]', password: 'input[name="passwd"]', totp: 'input[name="otc"]' },
  'idmsa.apple.com': { username: '#account_name_text_field', password: '#password_text_field' },
  'appleid.apple.com': { username: '#account_name_text_field', password: '#password_text_field' },
  'amazon.com': { username: '#ap_email', password: '#ap_password', totp: '#auth-mfa-otpcode' },
  'amazon.ca': { username: '#ap_email', password: '#ap_password', totp: '#auth-mfa-otpcode' },
  'amazon.co.uk': { username: '#ap_email', password: '#ap_password', totp: '#auth-mfa-otpcode' },
  'github.com': { username: '#login_field', password: '#password', totp: '#app_totp' },
  'login.yahoo.com': { username: '#login-username', password: '#login-passwd' },
  'paypal.com': { username: '#email', password: '#password' },
  'facebook.com': { username: '#email', password: '#pass' },
  'instagram.com': { username: 'input[name="username"]', password: 'input[name="password"]' },
  'x.com': { username: 'input[autocomplete="username"]', password: 'input[name="password"]' },
  'linkedin.com': { username: '#username', password: '#password' },
  'netflix.com': { username: 'input[name="userLoginId"]', password: 'input[name="password"]' },
  'discord.com': { username: 'input[name="email"]', password: 'input[name="password"]' },
  'reddit.com': { username: '#login-username', password: '#login-password' },
  'signin.ebay.com': { username: '#userid', password: '#pass' },
  'id.atlassian.com': { username: '#username', password: '#password' },
  'login.salesforce.com': { username: '#username', password: '#password' },
  'dropbox.com': { username: 'input[name="login_email"]', password: 'input[name="login_password"]' },
  // the test pages (test-browser.mjs): a login whose fields say nothing about what they are
  'assist.example': { username: '#who', password: '#secret', totp: '#code' },
};

/** The rule for a page: its host, or the nearest parent domain with one (www.amazon.com uses amazon.com's). */
export function ruleFor(url) {
  let host;
  try { host = new URL(url).hostname.toLowerCase(); } catch { return null; }
  for (let h = host; h.includes('.'); h = h.slice(h.indexOf('.') + 1)) if (Object.hasOwn(RULES, h)) return RULES[h];
  return null;
}
