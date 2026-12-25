// Buying from an ad on a small phone (360 x 740): product page, WhatsApp, guest checkout, failed payment, retry, webhook,
// measurement and the admin sales report. LOCAL, THROWAWAY stack only: it edits product 1 and places orders.
//   1. Backend: run com.example.ecommerce.LocalShopWithFakePayments (backend test sources; it never contacts Razorpay) with
//      SPRING_PROFILES_ACTIVE=dev PAYMENT_PROVIDER=razorpay COD_ENABLED=false STORE_WHATSAPP=919876543210 GA_MEASUREMENT_ID=G-TEST12345
//   2. Frontend: VITE_API_URL=http://localhost:8080/api npx vite --port 4200
//   3. npm i --no-save puppeteer-core ; node e2e/guest-checkout.e2e.mjs
import puppeteer from 'puppeteer-core';
import path from 'node:path';
import { createHmac } from 'node:crypto';

const BASE = process.env.BASE_URL || 'http://127.0.0.1:4200';
const API = process.env.API_URL || 'http://localhost:8080/api';
const OUT = path.resolve(process.env.SHOT_DIR || '.');
const results = [];
const ok = (name, cond, extra = '') => { results.push(!!cond); console.log(`${cond ? 'PASS' : 'FAIL'}  ${name} ${cond ? '' : extra}`); };
const wait = (ms) => new Promise(r => setTimeout(r, ms));
const hmac = (secret, data) => createHmac('sha256', secret).update(data).digest('hex');
const json = async (url, options = {}) => { const r = await fetch(API + url, options); const t = await r.text(); return { status: r.status, body: t ? JSON.parse(t) : null }; };

// ---------- setup: the saree of the ad, and a pixel ID
const admin = (await json('/auth/signin', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: process.env.ADMIN_PASSWORD || 'admin123' }) })).body;
const AH = { 'Content-Type': 'application/json', Authorization: `Bearer ${admin.token}` };
const p1 = (await json('/admin/products', { headers: AH })).body.find(p => p.id === 1);
const saved = await json('/products/1', { method: 'PUT', headers: AH, body: JSON.stringify({ ...p1, categoryId: p1.category.id, price: 899, deal: false, dealPrice: null, stockQuantity: 8, sku: 'TEST-899', fabric: 'Test fabric', lengthMeters: 6.3, blouseIncluded: null, careInstructions: null }) });
ok('setup: admin saves price, code, fabric and length', saved.status === 200, JSON.stringify(saved));
ok('setup: admin saves the Meta Pixel ID', (await json('/admin/analytics-settings', { method: 'PUT', headers: AH, body: JSON.stringify({ metaPixelId: '123456789012345' }) })).status === 200);
const stock = async () => (await json('/products/1')).body.stockQuantity;
const stockAtStart = await stock();

const browser = await puppeteer.launch({ executablePath: process.env.CHROME_PATH || 'C:/Program Files/Google/Chrome/Application/chrome.exe', headless: 'new', args: ['--no-sandbox'] });
process.on('uncaughtException', async (e) => { console.log('FAIL  stopped early:', e.stack); await browser.close().catch(() => {}); process.exit(1); });
const FAKE_RAZORPAY = `window.Razorpay = class { constructor(o) { this.o = o; }
  open() { const d = this.d = document.createElement('div'); d.id = 'rzp'; d.style = 'position:fixed;inset:0;z-index:9999;background:#fffd;padding:80px 20px';
    d.innerHTML = '<button id="rzp-pay">Pay</button> <button id="rzp-close">Close</button>'; document.body.appendChild(d);
    d.querySelector('#rzp-close').onclick = () => { d.remove(); this.o.modal.ondismiss(); };
    d.querySelector('#rzp-pay').onclick = async () => { d.remove(); const id = 'pay_' + Date.now();
      this.o.handler({ razorpay_order_id: this.o.order_id, razorpay_payment_id: id, razorpay_signature: await window.signPayment(this.o.order_id + '|' + id) }); }; }
  close() { this.d.remove(); this.o.modal.ondismiss(); } };`;

let pinDirectory = true;
const errors = [];
async function phone() {
  const ctx = await browser.createBrowserContext();
  const page = await ctx.newPage();
  await page.setViewport({ width: 360, height: 740, deviceScaleFactor: 2, isMobile: true, hasTouch: true });
  page.on('pageerror', e => errors.push(e.message));
  await page.exposeFunction('signPayment', (data) => hmac('local-key-secret', data));
  await page.setRequestInterception(true);
  page.on('request', (r) => {
    const u = r.url();
    const cors = { 'access-control-allow-origin': '*' };
    if (u.includes('checkout.razorpay.com')) r.respond({ contentType: 'text/javascript', body: FAKE_RAZORPAY });
    else if (u.includes('api.postalpincode.in')) {
      if (pinDirectory) r.respond({ headers: cors, contentType: 'application/json', body: JSON.stringify([{ Status: 'Success', PostOffice: [{ District: 'Hyderabad', State: 'Telangana' }] }]) });
      else r.respond({ status: 503, headers: cors, body: '' });
    } else if (/googletagmanager|facebook|accounts\.google|gstatic|truecaller/.test(u)) r.abort();
    else r.continue();
  });
  await page.evaluateOnNewDocument(() => { try { sessionStorage.setItem('rsm_logo_drawn', '1'); } catch { /* no storage */ } });
  return page;
}
const text = (page) => page.evaluate(() => document.body.innerText);
const events = (page) => page.evaluate(() => [
  ...(window.fbq?.queue || []).filter(a => a[0] === 'track').map(a => ({ name: a[1], data: a[2], id: a[3]?.eventID })),
  ...(window.dataLayer || []).filter(a => a[0] === 'event').map(a => ({ name: a[1], data: a[2] }))]);
const named = async (page, n) => (await events(page)).filter(e => e.name === n);
const noSideScroll = async (page, name) => { const w = await page.evaluate(() => document.documentElement.scrollWidth); ok(`${name} fits 360px without sideways scrolling`, w <= 360, `(${w}px)`); };
const at = (page, start) => page.waitForFunction((s) => location.pathname.startsWith(s), { timeout: 12000 }, start).then(() => true, () => false);
const tap = async (page, sel, t = '') => {
  const h = await page.waitForFunction((s, x) => [...document.querySelectorAll(s)].find(e => e.offsetParent !== null && e.textContent.includes(x)), { timeout: 10000 }, sel, t);
  await h.evaluate(e => e.click());
};
const shot = (page, name, fullPage = false) => page.screenshot({ path: path.join(OUT, `ad-${name}.png`), fullPage });
const box = (page, sel) => page.$eval(sel, e => { const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom }; });

// ---------- 1. landing on the saree from the ad
const page = await phone();
await page.goto(`${BASE}/products/1?utm_source=meta&utm_medium=ctwa&utm_campaign=saree899&utm_content=v1&fbclid=IwAR1`, { waitUntil: 'networkidle2' });
await page.waitForSelector('.consent');
ok('cookie question does not cover the buy bar', (await box(page, '.consent')).bottom <= (await box(page, '.mobile-buy')).top + 1);
ok('nothing is measured before the cookie answer', (await events(page)).length === 0);
await shot(page, '1-product-cookies');
await tap(page, '.consent button', 'Accept');
await wait(300);
ok('page view and ViewContent once after accepting', (await named(page, 'PageView')).length === 1 && (await named(page, 'ViewContent')).length === 1);
const pdp = await page.$eval('.pdp-info', e => e.innerText);
ok('price, delivery and total are shown together', /₹899/.test(pdp) && /₹99/.test(pdp) && /₹998/.test(pdp), pdp.slice(0, 400));
ok('filled details are shown, empty ones are hidden', /6\.30 metres/.test(pdp) && /Test fabric/.test(pdp) && !/Blouse piece/.test(pdp) && !/\bCare\b/.test(pdp));
ok('buy bar has Buy now and WhatsApp', /Buy now[\s\S]*WhatsApp/.test(await page.$eval('.mobile-buy', e => e.innerText)));
ok('the floating chat button does not repeat it', await page.$eval('.wa-fab', e => getComputedStyle(e).display === 'none'));
const wa = new URL(await page.$eval('.mobile-buy a', a => a.href));
const message = wa.searchParams.get('text');
ok('WhatsApp opens the shop number with name, code, price, link and PIN line', wa.pathname === '/919876543210' && message.includes(p1.name) && message.includes('Code: TEST-899')
  && message.includes('₹899') && message.includes('/products/1\n') && !message.includes('utm_') && message.endsWith('Naa PIN code: '), message);
await noSideScroll(page, 'product page');
await shot(page, '2-product');
await shot(page, '2-product-full', true);
await page.evaluate(() => { const a = document.querySelector('.mobile-buy a'); a.removeAttribute('target'); a.addEventListener('click', e => e.preventDefault()); a.click(); });
const contact = (await named(page, 'Contact'))[0];
ok('WhatsApp click is measured with the saree and page', (await named(page, 'whatsapp_click')).length === 1 && contact?.data.content_ids[0] === '1' && contact.data.page_location.includes('/products/1'));

// ---------- 2. guest cart and checkout
await tap(page, '.mobile-buy button', 'Buy now');
ok('Buy now goes to checkout without signing in', await at(page, '/checkout'), page.url());
await page.waitForSelector('#ck-fullName');
ok('only name, phone, address and PIN are asked', !(await page.$('#ck-city')) && !(await page.$('#ck-state')) && !(await page.$('#email')));
await page.type('#ck-fullName', 'Asha Devi');
await page.type('#ck-phone', '9876501234');
await page.type('#ck-line1', '12 Lake Road');
await page.type('#ck-pincode', '500001');
await page.waitForSelector('.ck-hint');
ok('city and state come from the PIN code', /Hyderabad, Telangana/.test(await page.$eval('.ck-hint', e => e.innerText)));
ok('checkout total is ₹998', /₹998\.00/.test(await page.$eval('.ck-totals .grand', e => e.innerText)));
await noSideScroll(page, 'checkout');
await shot(page, '4-checkout', true);
await page.click('.policy-accept input');
await tap(page, '.ck-mobilebar button', 'Pay now');
ok('the order gets its own payment page', await at(page, '/order/payment/'), await text(page));

// ---------- 3. failed payment, reload, retry
await page.waitForSelector('#rzp-close');
ok('one saree is held while paying', await stock() === stockAtStart - 1);
await page.click('#rzp-close');
await page.waitForFunction(() => /Payment not completed/.test(document.body.innerText), { timeout: 8000 });
ok('a failed payment offers an easy retry', /Try again · ₹998/.test(await text(page)));
ok('no sale is reported for an unpaid order', (await named(page, 'Purchase')).length === 0 && (await named(page, 'purchase')).length === 0);
await noSideScroll(page, 'failed payment page');
await shot(page, '5-payment-failed', true);
await page.reload({ waitUntil: 'networkidle2' });
await page.waitForFunction(() => /Try again/.test(document.body.innerText), { timeout: 8000 }).catch(() => {});
ok('a reload keeps the order and does not reopen the payment window', /Try again/.test(await text(page)) && !(await page.$('#rzp')));
await tap(page, 'button', 'Try again');
await page.waitForSelector('#rzp-pay');
await page.click('#rzp-pay');
ok('paying on the second try reaches the confirmation', await at(page, '/order/success'), page.url());
await page.waitForSelector('.success-no');
const number = await page.$eval('.success-no', e => e.innerText);
const [sale] = await named(page, 'Purchase');
ok('one Purchase with the order number, ₹998 and the saree', (await named(page, 'Purchase')).length === 1 && sale.id === number && sale.data.value === 998
  && sale.data.currency === 'INR' && sale.data.content_ids.join() === '1' && sale.data.content_type === 'product', JSON.stringify(sale));
await page.evaluate(() => document.querySelector('.success-grid').scrollIntoView());
await wait(3500); // the celebration has to finish before the picture
await noSideScroll(page, 'confirmation');
await shot(page, '6-success', true);
await page.reload({ waitUntil: 'networkidle2' });
ok('refreshing the confirmation does not send it again', (await named(page, 'Purchase')).length === 0 && (await named(page, 'purchase')).length === 0);
ok('nothing personal is in any event', !/Asha|98765|Lake Road/.test(JSON.stringify(await events(page))));

// ---------- 4. the customer pays in the UPI app and closes the page; Razorpay tells the server twice
const second = await phone();
pinDirectory = false;
await second.goto(`${BASE}/products/1`, { waitUntil: 'networkidle2' });
await tap(second, '.consent button', 'Accept');
await second.evaluate(() => [...document.querySelectorAll('.pdp-info button')].find(b => /Add to cart/.test(b.textContent)).click());
await wait(1500);
await second.goto(`${BASE}/cart`, { waitUntil: 'networkidle2' });
await noSideScroll(second, 'cart');
await shot(second, '3-cart', true);
await tap(second, 'button', 'Proceed to checkout');
await second.waitForSelector('#ck-fullName');
await second.type('#ck-fullName', 'Ravi');
await second.type('#ck-phone', '9876501235');
await second.type('#ck-line1', '4 Temple Street');
await second.type('#ck-pincode', '506002');
await second.waitForSelector('#ck-city', { timeout: 9000 }).catch(() => {});
ok('city and state are asked when the PIN code lookup fails', await second.$('#ck-city'));
await second.type('#ck-city', 'Warangal');
await second.select('#ck-state', 'Telangana');
await second.click('.policy-accept input');
await tap(second, '.ck-mobilebar button', 'Pay now');
await second.waitForSelector('#rzp-pay');
const before = await stock();
const orderId = new URL(second.url()).pathname.split('/').pop();
const token = await second.evaluate(() => localStorage.getItem('infinity_token'));
const mine = { headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' } };
const { body: session } = await json(`/orders/${orderId}/pay`, { method: 'POST', ...mine });
const hook = JSON.stringify({ event: 'payment.captured', payload: { payment: { entity: { id: 'pay_upi_1', order_id: session.providerOrderId } } } });
const deliver = (signature) => fetch(`${API}/payments/razorpay/webhook`, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Razorpay-Signature': signature }, body: hook }).then(r => r.status);
ok('a webhook with a wrong signature is refused', await deliver('00') === 401 && (await json(`/orders/${orderId}`, mine)).body.paymentStatus === 'PENDING');
const good = hmac('local-webhook-secret', hook);
ok('the same webhook twice is accepted', (await Promise.all([deliver(good), deliver(good)])).every(s => s === 200));
ok('it makes one paid order and takes no extra stock', (await json('/orders/history', mine)).body.length === 1 && (await json(`/orders/${orderId}`, mine)).body.paymentStatus === 'PAID' && await stock() === before);
ok('the open page moves to the confirmation by itself', await at(second, '/order/success'), second.url());
ok('and reports the sale once', (await named(second, 'Purchase')).length === 1);

// ---------- 5. admin report
const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date());
const report = (await json(`/admin/insights/sales-report?from=${today}&to=${today}`, { headers: AH })).body;
ok('the report shows the ad, city and PIN code of paid orders', report.bySource.some(r => r.label === 'meta / saree899') && report.byCity.some(r => r.label === 'Hyderabad') && report.byPincode.some(r => r.label === '506002'), JSON.stringify(report));
ok('the report names no customer', !/Asha|Ravi|98765/.test(JSON.stringify(report)));
const desk = await (await browser.createBrowserContext()).newPage();
desk.on('pageerror', e => errors.push(e.message));
await desk.setViewport({ width: 1280, height: 900 });
await desk.goto(BASE, { waitUntil: 'domcontentloaded' });
await desk.evaluate((a) => { localStorage.setItem('infinity_token', a.token); localStorage.setItem('infinity_user', JSON.stringify(a)); localStorage.setItem('infinity_analytics_consent', 'no'); }, admin);
await desk.goto(`${BASE}/admin?tab=sales`, { waitUntil: 'networkidle2' });
await desk.waitForSelector('.sales-tables', { timeout: 8000 }).catch(() => {});
ok('admin page shows the sales report and the Pixel ID box', await desk.$('.sales-tables') && await desk.$eval('#px-id', e => e.value) === '123456789012345');
await shot(desk, '7-admin-sales', true);
await desk.goto(`${BASE}/admin?editId=1`, { waitUntil: 'networkidle2' });
await desk.waitForSelector('#length', { timeout: 8000 }).catch(() => {});
await desk.select('#blouse', 'true');
await desk.evaluate(() => [...document.querySelectorAll('.savebar button')].find(b => /Save changes/.test(b.textContent)).click());
await wait(1500);
const edited = (await json('/products/1')).body;
ok('saving in admin keeps fabric and length and sets the blouse piece', edited.fabric === 'Test fabric' && Number(edited.lengthMeters) === 6.3 && edited.blouseIncluded === true, JSON.stringify(edited));
await shot(desk, '8-admin-list', true);

ok('no script errors on any page', errors.length === 0, errors.join(' | '));
await browser.close();
const failed = results.filter(r => !r).length;
console.log(`\n${results.length - failed}/${results.length} passed`);
process.exit(failed ? 1 : 0);
