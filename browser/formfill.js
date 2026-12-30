// Fills a card or an identity into the page's form, run in the page by chrome.scripting (so it must stay self-contained).
// Fields are recognised by their autocomplete attribute first (cc-number, given-name, postal-code…), then by name, id,
// label and placeholder, as browsers do. Only visible, empty-or-ours fields that take text are filled.
export function fillForm(values) {
  const RULES = {
    ccName: [/^cc-name$/, /(card.?holder|name.?on.?card|cc.?name|nameoncard)/i],
    ccNumber: [/^cc-number$/, /(card.?number|cc.?num|cardnum|ccnumber|credit.?card|\bpan\b)/i],
    ccExp: [/^cc-exp$/, /(expir|exp.?date|mm.?\/?.?yy|valid.?thru)/i],
    ccExpMonth: [/^cc-exp-month$/, /(exp.?month|ccmonth|card.?month|\bmm\b)/i],
    ccExpYear: [/^cc-exp-year$/, /(exp.?year|ccyear|card.?year|\byy(yy)?\b)/i],
    ccCode: [/^cc-csc$/, /(cvv|cvc|csc|security.?code|card.?code|cid)/i],
    name: [/^name$/, /^(full.?name|your.?name|name)$/i],
    title: [/^honorific-prefix$/, /^(title|salutation|prefix)$/i],
    firstName: [/^given-name$/, /(first.?name|given.?name|fname|forename)/i],
    middleName: [/^additional-name$/, /(middle.?name|mname)/i],
    lastName: [/^family-name$/, /(last.?name|family.?name|surname|lname)/i],
    company: [/^organization$/, /(company|organi[sz]ation|business)/i],
    email: [/^email$/, /e.?mail/i],
    phone: [/^tel(-national)?$/, /(phone|mobile|tel\b|telephone|cell)/i],
    address1: [/^(street-address|address-line1)$/, /(address.?(line)?.?1|street|addr1|^address$)/i],
    address2: [/^address-line2$/, /(address.?(line)?.?2|addr2|apt|suite|unit)/i],
    address3: [/^address-line3$/, /(address.?(line)?.?3|addr3)/i],
    city: [/^address-level2$/, /(city|town|locality|suburb)/i],
    state: [/^address-level1$/, /(state|province|region|county)/i],
    postalCode: [/^postal-code$/, /(zip|postal|post.?code|postcode)/i],
    country: [/^country(-name)?$/, /country/i],
    username: [/^username$/, /(user.?name|login)/i],
  };
  const visible = (el) => { const r = el.getBoundingClientRect(), s = getComputedStyle(el); return r.width > 2 && r.height > 2 && s.visibility !== 'hidden' && s.display !== 'none' && !el.disabled && !el.readOnly; };
  const text = (el) => [el.name, el.id, el.placeholder, el.getAttribute('aria-label'), el.labels?.[0]?.textContent, el.getAttribute('data-testid')].filter(Boolean).join(' ');
  const fields = [...document.querySelectorAll('input, select, textarea')].filter((el) => visible(el) && !['hidden', 'password', 'submit', 'button', 'checkbox', 'radio', 'file', 'image', 'reset'].includes(el.type));
  const used = new Set();
  const set = (el, v) => {
    if (el.tagName === 'SELECT') {
      const want = String(v).toLowerCase();
      const opt = [...el.options].find((o) => o.value.toLowerCase() === want || o.text.trim().toLowerCase() === want)
        || [...el.options].find((o) => /^\d+$/.test(want) && Number(o.value) === Number(want))
        || [...el.options].find((o) => want.length > 2 && (o.text.toLowerCase().startsWith(want) || want.startsWith(o.text.trim().toLowerCase())) && o.text.trim());
      if (!opt) return false;
      el.value = opt.value;
    } else {
      const setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value')?.set;
      setter ? setter.call(el, v) : (el.value = v);
    }
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    return true;
  };
  let filled = 0;
  for (const [key, value] of Object.entries(values)) {
    if (!value || !RULES[key]) continue;
    const [ac, words] = RULES[key];
    const el = fields.find((f) => !used.has(f) && ac.test((f.getAttribute('autocomplete') || '').replace(/^(section-\S+\s+)?(shipping|billing)\s+/, '').trim()))
      || fields.find((f) => !used.has(f) && !f.getAttribute('autocomplete')?.match(/^cc-|given|family|postal|address|tel|email/) && words.test(text(f)));
    if (!el) continue;
    if (set(el, value)) { used.add(el); filled++; }
  }
  return filled;
}

/** The values to fill for a decrypted card or identity (vault.js shape). */
export function valuesOf(i) {
  if (i.type === 3) {
    const c = i.card || {}, mm = String(c.expMonth || '').padStart(2, '0'), yy = String(c.expYear || '');
    return { ccName: c.cardholderName, ccNumber: c.number, ccExpMonth: c.expMonth ? mm : '', ccExpYear: yy, ccExp: c.expMonth && yy ? `${mm}/${yy.slice(-2)}` : '', ccCode: c.code };
  }
  const d = i.identity || {};
  return { ...d, name: ['firstName', 'middleName', 'lastName'].map((k) => d[k]).filter(Boolean).join(' ') };
}
