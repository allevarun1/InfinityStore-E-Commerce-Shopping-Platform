// Remembers which ad or link brought the shopper, so a paid order can show its source.
// Nothing is saved, and nothing is sent with an order, until the shopper accepts cookies: before that the values live only
// in this page's memory. A newer tagged link replaces an older one; an untagged visit changes nothing.
import { getConsent } from './analytics.js';

const KEY = 'infinity_attribution';
const KEEP_MS = 30 * 24 * 60 * 60 * 1000;
const FIELDS = { utm_source: 'utmSource', utm_medium: 'utmMedium', utm_campaign: 'utmCampaign', utm_content: 'utmContent', fbclid: 'fbclid' };
const MAX = { fbclid: 500 };

let landing = null;

export function readAttribution(search) {
  const params = new URLSearchParams(search);
  const found = {};
  for (const [param, field] of Object.entries(FIELDS)) {
    const v = (params.get(param) || '').trim().slice(0, MAX[field] || 150);
    if (v) found[field] = v;
  }
  return Object.keys(found).length ? found : null;
}

function save() {
  if (!landing) return;
  try { localStorage.setItem(KEY, JSON.stringify({ ...landing, at: Date.now() })); } catch { /* storage unavailable */ }
}

/** Called once when the site opens, before anything changes the address. */
export function captureLanding(search = window.location.search) {
  landing = readAttribution(search) || landing;
  if (getConsent() === 'yes') save();
}

export function attributionConsentChanged(value) {
  if (value === 'yes') { save(); return; }
  landing = null;
  try { localStorage.removeItem(KEY); } catch { /* storage unavailable */ }
}

/** For the checkout request; undefined when unknown or when cookies were not accepted. */
export function currentAttribution() {
  if (getConsent() !== 'yes') return undefined;
  if (landing) return landing;
  try {
    const { at, ...saved } = JSON.parse(localStorage.getItem(KEY) || 'null') || {};
    return at && Date.now() - at < KEEP_MS ? saved : undefined;
  } catch { return undefined; }
}
