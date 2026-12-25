// Run with: npm test
import { test } from 'node:test';
import assert from 'node:assert/strict';

let store; let seq = 0;

/** A fresh browser: empty storage unless told otherwise, and a new copy of the modules (as after a page load). */
async function browser({ url = 'https://shop.test/', storage = {} } = {}) {
  store = { ...storage };
  globalThis.localStorage = {
    getItem: k => (k in store ? store[k] : null), setItem: (k, v) => { store[k] = String(v); }, removeItem: k => { delete store[k]; },
  };
  globalThis.document = {
    title: 'Page', head: { appendChild() {} }, createElement: () => ({}),
    getElementsByTagName: () => [{ parentNode: { insertBefore() {} } }], addEventListener() {}, removeEventListener() {},
  };
  globalThis.window = { location: new URL(url) };
  return import(`../src/lib/analytics.js?${++seq}`);
}
const INFO = { gaMeasurementId: 'G-TEST12345', metaPixelId: '123456789012345', whatsappNumber: '919876543210' };
const collect = () => {
  const ga = (window.dataLayer || []).filter(a => a[0] === 'event').map(a => ({ to: 'ga', name: a[1], data: a[2] }));
  const fb = (window.fbq?.queue || []).filter(a => a[0] === 'track').map(a => ({ to: 'meta', name: a[1], data: a[2], options: a[3] }));
  return [...ga, ...fb];
};
const named = (n) => collect().filter(e => e.name === n);
const go = (path) => { window.location = new URL(path, 'https://shop.test'); };
const order = (over = {}) => ({
  id: 7, trackingNumber: 'RSM-1001', totalPrice: '998.00', taxAmount: 0, shippingAmount: 99, paymentStatus: 'PAID', paymentMethod: 'ONLINE',
  testPayment: false, phoneNumber: '9876543210', shippingAddress: 'Asha, 12 Lake Road',
  orderItems: [{ quantity: 1, price: '899.00', product: { id: 42, name: 'Pattu saree' } }], ...over,
});
const YES = { infinity_analytics_consent: 'yes' };

test('a paid order sends one Purchase with the order number as its event ID', async () => {
  const a = await browser({ storage: YES });
  a.configure(INFO);
  a.track.purchase(order());
  const [meta] = named('Purchase');
  assert.deepEqual(meta.data, { value: 998, currency: 'INR', content_type: 'product', content_ids: ['42'] });
  assert.deepEqual(meta.options, { eventID: 'RSM-1001' });
  const [ga] = named('purchase');
  assert.equal(ga.data.transaction_id, 'RSM-1001');
  assert.equal(ga.data.value, 998);
});

test('refreshing or reopening the success page does not send it again', async () => {
  let a = await browser({ storage: YES });
  a.configure(INFO);
  a.track.purchase(order()); a.track.purchase(order());
  assert.equal(named('Purchase').length, 1);
  a = await browser({ storage: store });
  a.configure(INFO);
  a.track.purchase(order());
  assert.equal(named('Purchase').length, 0);
  assert.equal(named('purchase').length, 0);
});

test('unpaid, failed, refunded, cash-not-collected and test orders are never counted', async () => {
  const a = await browser({ storage: YES });
  a.configure(INFO);
  for (const over of [{ paymentStatus: 'PENDING' }, { paymentStatus: 'FAILED' }, { paymentStatus: 'REFUNDED' },
    { paymentMethod: 'COD', paymentStatus: 'PENDING' }, { testPayment: true }]) a.track.purchase(order(over));
  assert.equal(named('Purchase').length + named('purchase').length, 0);
});

test('a payment confirmed after the shopper left is counted when they come back, older orders are not', async () => {
  let a = await browser({ storage: YES });
  a.configure(INFO);
  a.expectPayment(order({ paymentStatus: 'PENDING' }));
  a = await browser({ storage: store });
  a.configure(INFO);
  a.settlePurchases([order(), order({ trackingNumber: 'RSM-0001' })]);
  assert.deepEqual(named('Purchase').map(e => e.options.eventID), ['RSM-1001']);
});

test('nothing is loaded or sent before cookies are accepted, and nothing after declining', async () => {
  const a = await browser();
  a.track.viewItem({ id: 42, name: 'Pattu saree', price: 899 }); // even before the store details have loaded
  a.configure(INFO);
  a.track.purchase(order());
  assert.equal(window.fbq, undefined);
  assert.equal(window.dataLayer, undefined);
  a.setConsent('yes');
  assert.equal(named('ViewContent').length, 1);
  assert.equal(named('Purchase').length, 1);

  const b = await browser();
  b.configure(INFO);
  b.track.viewItem({ id: 42, name: 'Pattu saree', price: 899 });
  b.setConsent('no');
  b.track.purchase(order());
  assert.equal(window.fbq, undefined);
  assert.equal(collect().length, 0);
});

test('each page is viewed once, and Meta\'s own history tracking is off', async () => {
  const a = await browser({ storage: YES });
  a.pageView(); // the router asks before the store details have loaded
  a.configure(INFO);
  assert.equal(named('PageView').length, 1);
  assert.equal(window.fbq.disablePushState, true);
  go('/products/42'); a.pageView();
  assert.equal(named('PageView').length, 2);
  assert.equal(named('page_view').length, 2);
});

test('Meta is told to count every page, not only the first', async () => {
  const a = await browser({ storage: YES });
  a.configure(INFO);
  assert.equal(window.fbq.allowDuplicatePageViews, true, 'without this fbevents.js drops every PageView after the first');
});

test('every Google event carries the page it happened on', async () => {
  const a = await browser({ url: 'https://shop.test/?utm_source=meta', storage: YES });
  a.configure(INFO);
  const config = window.dataLayer.find(c => c[0] === 'config');
  assert.equal(config[2].page_location, undefined, 'an address in config would override every later one');
  go('/products/42'); a.pageView();
  const p = { id: 42, name: 'Pattu saree', price: 899 };
  a.track.viewItem(p); a.track.addToCart(p); a.track.beginCheckout({ total: 998, lines: [{ productId: 42 }] }); a.track.purchase(order()); a.track.subscribe();
  for (const n of ['page_view', 'view_item', 'add_to_cart', 'begin_checkout', 'purchase', 'generate_lead']) {
    assert.equal(named(n).at(-1).data.page_location, 'https://shop.test/products/42', n);
  }

  const b = await browser({ url: 'https://shop.test/products/42' });
  b.configure(INFO);
  b.track.viewItem(p);
  go('/cart');
  b.setConsent('yes');
  assert.equal(named('view_item')[0].data.page_location, 'https://shop.test/products/42', 'an event that waited for consent keeps its own page');
});

test('campaign tags stay in the page address, codes and emails do not', async () => {
  const a = await browser({ url: 'https://shop.test/products/42?utm_source=meta&fbclid=abc&token=secret&email=a%40b.c', storage: YES });
  a.configure(INFO);
  assert.equal(named('page_view')[0].data.page_location, 'https://shop.test/products/42?utm_source=meta&fbclid=abc');
  const b = await browser({ url: 'https://shop.test/reset-password?email=a%40b.c&code=123456', storage: YES });
  b.configure(INFO); b.pageView();
  assert.equal(window.fbq, undefined, 'the pixel is not loaded on a reset link');
});

test('a WhatsApp click reports the saree and the page, nothing personal', async () => {
  const a = await browser({ url: 'https://shop.test/products/42?utm_source=meta', storage: YES });
  a.configure(INFO);
  a.track.whatsappClick(a.shopChat('https://wa.me/919876543210?text=Hi', '/products/42').productId);
  const page_location = 'https://shop.test/products/42?utm_source=meta';
  assert.deepEqual(named('whatsapp_click')[0].data, { page_location, item_id: '42' });
  assert.deepEqual(named('Contact')[0].data, { page_location, content_ids: ['42'], content_type: 'product' });
  assert.equal(a.shopChat('https://wa.me/?text=share', '/refer'), undefined, 'sharing with a friend is not a contact');
  assert.doesNotMatch(JSON.stringify(collect()), /9876543210|Asha|Lake Road/);
});

test('the ad source is kept from the landing page to checkout, only with consent', async () => {
  const landing = 'https://shop.test/products/42?utm_source=meta&utm_medium=ctwa&utm_campaign=saree899&utm_content=v1&fbclid=IwAR1';
  const expected = { utmSource: 'meta', utmMedium: 'ctwa', utmCampaign: 'saree899', utmContent: 'v1', fbclid: 'IwAR1' };
  await browser({ url: landing });
  let at = await import(`../src/lib/attribution.js?${++seq}`);
  at.captureLanding();
  assert.equal(at.currentAttribution(), undefined);
  assert.equal(store.infinity_attribution, undefined, 'not saved before the shopper agrees');
  store.infinity_analytics_consent = 'yes';
  at.attributionConsentChanged('yes');
  go('/checkout');
  assert.deepEqual(at.currentAttribution(), expected);

  await browser({ url: 'https://shop.test/checkout', storage: store }); // the in-app browser reloaded
  at = await import(`../src/lib/attribution.js?${++seq}`);
  at.captureLanding();
  assert.deepEqual(at.currentAttribution(), expected);

  store.infinity_analytics_consent = 'no';
  at.attributionConsentChanged('no');
  assert.equal(at.currentAttribution(), undefined);
  assert.equal(store.infinity_attribution, undefined);
});

test('the WhatsApp message has the name, code, price, a clean link and the PIN code line', async () => {
  const { productMessage, whatsappLink } = await import('../src/lib/whatsapp.js');
  const p = { id: 42, name: "Vintage Pattu Saree's & more", sku: 'PAT-899', price: 1200, deal: true, dealPrice: 899 };
  const text = productMessage(p, 'https://rekhashoppingmall.com');
  assert.equal(text, "Hi Rekha Shopping Mall, I want this saree:\nVintage Pattu Saree's & more\nCode: PAT-899\nPrice: ₹899\n"
    + 'https://rekhashoppingmall.com/products/42\n\nNaa PIN code: ');
  assert.match(productMessage({ ...p, sku: null }, 'https://x.y'), /Code: 42\n/);
  assert.equal(new URL(whatsappLink('919876543210', text)).searchParams.get('text'), text);
});

test('delivery is added the way the server adds it', async () => {
  const { deliveryCharge } = await import('../src/lib/policy.js');
  assert.equal(deliveryCharge({ shippingFee: 99, freeShippingThreshold: null }, 899), 99);
  assert.equal(deliveryCharge({ shippingFee: 49, freeShippingThreshold: 999 }, 999), 49);
  assert.equal(deliveryCharge({ shippingFee: 49, freeShippingThreshold: 999 }, 1000), 0);
});
