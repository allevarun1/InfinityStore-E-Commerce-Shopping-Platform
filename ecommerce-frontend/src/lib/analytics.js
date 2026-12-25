// Optional GA4 + Meta pixel. Nothing loads unless the store has configured an id AND the visitor has accepted analytics
// cookies. Events that happen before that (the page is still asking, or the store details are still loading) wait in
// memory and are dropped if the visitor declines. No name, phone, email, address or typed text is ever sent.
const CONSENT_KEY = 'infinity_analytics_consent';
const SENT_KEY = 'infinity_purchases_sent';
const AWAITING_KEY = 'infinity_awaiting_payment';
const AWAITING_DAYS = 7;
let ids = { ga: null, meta: null };
let storeNumber = null;
let started = false;
let waiting = [];

export function getConsent() {
  try {
    return localStorage.getItem(CONSENT_KEY); // 'yes' | 'no' | null
  } catch {
    return null;
  }
}

export function setConsent(value) {
  try {
    localStorage.setItem(CONSENT_KEY, value);
  } catch {
    // ignore
  }
  if (value === 'yes') start();
  else waiting = [];
}

export function configure(info) {
  ids = { ga: info?.gaMeasurementId || null, meta: info?.metaPixelId || null };
  storeNumber = info?.whatsappNumber || null;
  if (getConsent() === 'yes') start();
}

export const analyticsConfigured = () => Boolean(ids.ga || ids.meta);

/** Password-reset links carry a code and an email address, and admin is not shop traffic: never measured. */
const isPrivate = (path) => /^\/(reset-password|admin)(\/|$)/.test(path);
const KEEP_IN_ADDRESS = ['utm_source', 'utm_medium', 'utm_campaign', 'utm_content', 'utm_term', 'fbclid', 'gclid', 'category', 'view'];

/** The page address with only campaign and category details; anything else in the query string is left out. */
export function pageLocation(loc = window.location) {
  const all = new URLSearchParams(loc.search);
  const kept = new URLSearchParams();
  KEEP_IN_ADDRESS.forEach(k => { if (all.get(k)) kept.set(k, all.get(k)); });
  const query = kept.toString();
  return `${loc.origin}${loc.pathname}${query ? `?${query}` : ''}`;
}

function start() {
  // The pixel reads the address by itself, so it is not even loaded on a private page.
  if (started || !analyticsConfigured() || isPrivate(window.location.pathname)) return;
  started = true;
  if (ids.ga && /^G-[A-Z0-9]+$/.test(ids.ga)) {
    window.dataLayer = window.dataLayer || [];
    window.gtag = function gtag() { window.dataLayer.push(arguments); };
    window.gtag('js', new Date());
    // The address is set, not configured: one given in config would override the address of every later page.
    window.gtag('set', { page_location: pageLocation() });
    window.gtag('config', ids.ga, { send_page_view: false });
    const s = document.createElement('script');
    s.async = true;
    s.src = `https://www.googletagmanager.com/gtag/js?id=${ids.ga}`;
    document.head.appendChild(s);
  }
  if (ids.meta && /^\d{5,20}$/.test(ids.meta)) {
    /* eslint-disable */
    !function (f, b, e, v, n, t, s) {
      if (f.fbq) return; n = f.fbq = function () { n.callMethod ? n.callMethod.apply(n, arguments) : n.queue.push(arguments); };
      if (!f._fbq) f._fbq = n; n.push = n; n.loaded = !0; n.version = '2.0'; n.queue = []; t = b.createElement(e); t.async = !0;
      t.src = v; s = b.getElementsByTagName(e)[0]; s.parentNode.insertBefore(t, s);
    }(window, document, 'script', 'https://connect.facebook.net/en_US/fbevents.js');
    /* eslint-enable */
    window.fbq.disablePushState = true; // we send page views ourselves; Meta's own would count each page twice
    window.fbq.allowDuplicatePageViews = true; // otherwise Meta keeps only the first page view of a visit
    window.fbq('set', 'autoConfig', false, ids.meta); // no automatic reading of buttons and form fields
    window.fbq('init', ids.meta);
  }
  pageView();
  const events = waiting;
  waiting = [];
  events.forEach(send => send());
}

/** Sends now, or keeps the event until the visitor answers the cookie question. The event gets the page it happened on. */
function send(event) {
  if (isPrivate(window.location.pathname) || getConsent() === 'no') return;
  const page_location = pageLocation();
  if (started && getConsent() === 'yes') event(page_location);
  else if (waiting.length < 20) waiting.push(() => event(page_location));
}

export function pageView() {
  if (getConsent() !== 'yes' || isPrivate(window.location.pathname)) return;
  if (!started) { start(); return; } // start() sends this page's view itself
  const page_location = pageLocation();
  window.gtag?.('set', { page_location });
  window.gtag?.('event', 'page_view', { page_location, page_title: document.title });
  window.fbq?.('track', 'PageView');
}

const item = (p, quantity = 1) => ({
  item_id: String(p.id), item_name: p.name, item_category: p.category?.name,
  price: Number(p.deal && p.dealPrice != null && Number(p.dealPrice) < Number(p.price) ? p.dealPrice : p.price), quantity,
});

// ---- purchases ----

const memory = {};
function stored(key, fallback) {
  try { return JSON.parse(localStorage.getItem(key)) || memory[key] || fallback; } catch { return memory[key] || fallback; }
}
function store(key, value) {
  memory[key] = value;
  try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* storage unavailable: this page still remembers */ }
}
const awaiting = () => stored(AWAITING_KEY, []).filter(a => Date.now() - a.at < AWAITING_DAYS * 24 * 60 * 60 * 1000);

/** Remembers an order that is about to be paid, so its sale is counted even if the shopper returns only later. */
export function expectPayment(order) {
  store(AWAITING_KEY, [...awaiting().filter(a => a.no !== order.trackingNumber), { no: order.trackingNumber, at: Date.now() }].slice(-20));
}

/** Orders freshly loaded from the server: counts the ones this browser was waiting for and that are now paid. */
export function settlePurchases(orders) {
  const expected = new Set(awaiting().map(a => a.no));
  if (expected.size) orders.filter(o => expected.has(o.trackingNumber)).forEach(o => track.purchase(o));
}

export const track = {
  viewItem(p) {
    const it = item(p);
    send((page_location) => {
      window.gtag?.('event', 'view_item', { page_location, currency: 'INR', value: it.price, items: [it] });
      window.fbq?.('track', 'ViewContent', { content_ids: [String(p.id)], content_type: 'product', value: it.price, currency: 'INR' });
    });
  },
  addToCart(p, quantity = 1) {
    const it = item(p, quantity);
    send((page_location) => {
      window.gtag?.('event', 'add_to_cart', { page_location, currency: 'INR', value: it.price * quantity, items: [it] });
      window.fbq?.('track', 'AddToCart', { content_ids: [String(p.id)], content_type: 'product', value: it.price * quantity, currency: 'INR' });
    });
  },
  beginCheckout(quote) {
    if (!quote?.lines?.length) return;
    const value = Number(quote.total);
    send((page_location) => {
      window.gtag?.('event', 'begin_checkout', { page_location, currency: 'INR', value });
      window.fbq?.('track', 'InitiateCheckout', { value, currency: 'INR', content_ids: quote.lines.map(l => String(l.productId)), content_type: 'product' });
    });
  },
  /** One sale per order number, only for an order the server says is really paid. */
  purchase(order) {
    if (!order?.trackingNumber || order.testPayment || order.paymentStatus !== 'PAID') return;
    send((page_location) => {
      const sent = stored(SENT_KEY, []);
      if (sent.includes(order.trackingNumber)) return;
      store(SENT_KEY, [...sent, order.trackingNumber].slice(-100));
      store(AWAITING_KEY, awaiting().filter(a => a.no !== order.trackingNumber));
      const value = Number(order.totalPrice);
      const lines = (order.orderItems || []).filter(i => i.product?.id);
      window.gtag?.('event', 'purchase', {
        page_location, transaction_id: order.trackingNumber, currency: 'INR', value,
        tax: Number(order.taxAmount || 0), shipping: Number(order.shippingAmount || 0),
        items: lines.map(i => ({ item_id: String(i.product.id), item_name: i.product.name, price: Number(i.price), quantity: i.quantity })),
      });
      window.fbq?.('track', 'Purchase', {
        value, currency: 'INR', content_type: 'product', content_ids: [...new Set(lines.map(i => String(i.product.id)))],
      }, { eventID: order.trackingNumber });
    });
  },
  subscribe() {
    send((page_location) => {
      window.gtag?.('event', 'generate_lead', { page_location });
      window.fbq?.('track', 'Lead');
    });
  },
  whatsappClick(productId) {
    send((page_location) => {
      window.gtag?.('event', 'whatsapp_click', { page_location, ...(productId ? { item_id: String(productId) } : {}) });
      window.fbq?.('track', 'Contact', { page_location, ...(productId ? { content_ids: [String(productId)], content_type: 'product' } : {}) });
    });
  },
};

/** The saree a WhatsApp link is about, or undefined when the link does not open a chat with the shop. */
export function shopChat(href, pathname, number = storeNumber) {
  if (!number || !String(href).startsWith(`https://wa.me/${number}`)) return undefined;
  return { productId: /^\/products\/(\d+)/.exec(pathname)?.[1] || null };
}

/** One listener covers every link to the shop's WhatsApp, wherever it is on the site. */
export function installWhatsAppTracking() {
  const onClick = (e) => {
    const link = e.target.closest?.('a[href^="https://wa.me/"]');
    const chat = link && shopChat(link.href, window.location.pathname);
    if (chat) track.whatsappClick(chat.productId);
  };
  document.addEventListener('click', onClick, true);
  return () => document.removeEventListener('click', onClick, true);
}
