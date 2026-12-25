import React, { useState, useEffect, useRef, useCallback } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiService } from '../services/api';
import { useToast } from '../contexts/ToastContext';
import { useAuth, cartMerged } from '../contexts/AuthContext';
import { useStore } from '../contexts/StoreContext';
import { Loader } from './Loader';
import { track } from '../lib/analytics';
import { preloadCheckout } from '../lib/razorpay';
import { currentAttribution } from '../lib/attribution';
import { guestCart } from '../lib/guestCart';
import { inr, imageSrc } from '../lib/format';
import { REPLACE_PROMISE } from '../lib/policy';

const INDIAN_STATES = [
  'Andaman and Nicobar Islands', 'Andhra Pradesh', 'Arunachal Pradesh', 'Assam', 'Bihar', 'Chandigarh', 'Chhattisgarh',
  'Dadra and Nagar Haveli and Daman and Diu', 'Delhi', 'Goa', 'Gujarat', 'Haryana', 'Himachal Pradesh', 'Jammu and Kashmir',
  'Jharkhand', 'Karnataka', 'Kerala', 'Ladakh', 'Lakshadweep', 'Madhya Pradesh', 'Maharashtra', 'Manipur', 'Meghalaya',
  'Mizoram', 'Nagaland', 'Odisha', 'Puducherry', 'Punjab', 'Rajasthan', 'Sikkim', 'Tamil Nadu', 'Telangana', 'Tripura',
  'Uttar Pradesh', 'Uttarakhand', 'West Bengal',
];

const newKey = () =>
  (typeof crypto !== 'undefined' && crypto.randomUUID)
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random().toString(36).slice(2)}`;

const BLANK = { fullName: '', phone: '', line1: '', line2: '', city: '', state: '', pincode: '' };
const addressKey = (user) => `infinity_address_${user?.id ?? 'me'}`;

const fromSaved = (s) => ({ fullName: s.fullName, phone: s.phone, line1: s.line1, line2: s.line2 || '', city: s.city, state: s.state, pincode: s.pincode });

/** Matches map names ("NCT of Delhi", "Orissa", "Pondicherry", "Jammu & Kashmir") to the state list. */
function matchState(name) {
  const n = String(name || '').toLowerCase().replace(/&/g, 'and').replace(/^(the )?(nct of |national capital territory of |union territory of )/, '')
    .replace('orissa', 'odisha').replace('pondicherry', 'puducherry').replace('uttaranchal', 'uttarakhand').trim();
  return INDIAN_STATES.find(st => st.toLowerCase() === n) || '';
}

const validPin = (p) => { const pin = String(p || '').replace(/\s/g, ''); return /^[1-9]\d{5}$/.test(pin) ? pin : ''; };

function getJson(url, ms = 6000) {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), ms);
  return fetch(url, { signal: ctl.signal })
    .then(r => { if (!r.ok) throw new Error('lookup failed'); return r.json(); })
    .finally(() => clearTimeout(t));
}

/**
 * "Use my current location": the phone's GPS position, turned into street, area, city, state and PIN by
 * OpenStreetMap, with BigDataCloud as a backup for anything OpenStreetMap leaves out. Both are free and need no key.
 */
const position = (opts) => new Promise((resolve, reject) => navigator.geolocation.getCurrentPosition(resolve, reject, opts));

function locate() {
  if (!navigator.geolocation || !window.isSecureContext) {
    return Promise.reject(new Error('Location is not available on this device. Please type the address.'));
  }
  return position({ enableHighAccuracy: true, timeout: 12000, maximumAge: 60000 })
    // GPS often times out indoors: try once more with the quicker Wi-Fi / mobile-network position.
    .catch(err => (err.code === 1 ? Promise.reject(err) : position({ enableHighAccuracy: false, timeout: 10000, maximumAge: 300000 })))
    .catch(err => Promise.reject(new Error(err.code === 1
      ? 'Location permission is off. Allow location for this site in your browser settings, or type the address.'
      : 'Could not get your location. Turn on GPS and try again, or type the address.')))
    .then(async ({ coords }) => {
    const { latitude: lat, longitude: lon } = coords;
    const [osm, bdc] = await Promise.allSettled([
      getJson(`https://nominatim.openstreetmap.org/reverse?format=jsonv2&addressdetails=1&accept-language=en&lat=${lat}&lon=${lon}`),
      getJson(`https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=${lat}&longitude=${lon}&localityLanguage=en`),
    ]);
    const a = osm.status === 'fulfilled' ? osm.value.address || {} : {};
    const b = bdc.status === 'fulfilled' ? bdc.value || {} : {};
    if (!a.state && !b.principalSubdivision) throw new Error('Could not look up your location. Please type the address.');
    const house = [a.house_number, a.building || a.house_name].filter(Boolean).join(', ');
    const area = [a.road, a.neighbourhood || a.suburb || a.quarter || a.village || b.locality].filter(Boolean);
    return {
      line1: house.slice(0, 160),
      line2: [...new Set(area)].join(', ').slice(0, 160),
      city: (a.city || a.town || b.city || a.state_district || a.county || a.village || '').slice(0, 60),
      state: matchState(a.state) || matchState(b.principalSubdivision),
      pincode: validPin(a.postcode) || validPin(b.postcode),
    };
  });
}

/** One readable block for the courier label; the server stores it as the order's shipping address. */
const composeAddress = (a) =>
  [a.fullName.trim(), a.line1.trim(), a.line2.trim(), `${a.city.trim()}, ${a.state} - ${a.pincode.trim()}`]
    .filter(Boolean).join('\n');

export function Checkout() {
  const { currentUser, isLoggedIn, startGuestSession } = useAuth();
  const guest = !isLoggedIn();
  const { info } = useStore();
  const [addr, setAddr] = useState(BLANK);
  const [paymentMethod, setPaymentMethod] = useState('COD');
  const [quote, setQuote] = useState(null);
  const [options, setOptions] = useState({ cashOnDelivery: true, online: false, testMode: false });
  const canPay = options.cashOnDelivery || options.online;
  const [loading, setLoading] = useState(true);
  const [isSubmitting, setIsSubmitting] = useState(false);
  useEffect(() => { preloadCheckout(); }, []);
  const [errors, setErrors] = useState({});
  const [couponInput, setCouponInput] = useState('');
  const [coupon, setCoupon] = useState('');
  const [couponBusy, setCouponBusy] = useState(false);
  const [remember, setRemember] = useState(true);
  const [pinHint, setPinHint] = useState('');
  const [saved, setSaved] = useState([]);
  const [chosen, setChosen] = useState(null); // id of the saved address in use, or null for the form
  const [locating, setLocating] = useState(false);
  // The customer confirms the returns policy before paying.
  const [agreed, setAgreed] = useState(false);
  const [agreeNeeded, setAgreeNeeded] = useState(false);
  const agreeBox = useRef(null);
  // One key per checkout attempt: a double click or retry can never create two orders. Changed details are a new attempt.
  const attempt = useRef({ details: '', key: '' });
  const placed = useRef(false);
  // Guests are asked for the city and state only when the PIN code does not tell us.
  const [askArea, setAskArea] = useState(false);
  const toast = useToast();
  const navigate = useNavigate();

  const getQuote = useCallback((code) => (guest ? ApiService.guestQuote(guestCart.items(), code) : ApiService.cartQuote(code)), [guest]);

  // Guests: the price of the browser cart. Sarees that have since left the shop are taken out of it first.
  useEffect(() => {
    if (!guest || placed.current) return;
    document.title = 'Checkout | Rekha Shopping Mall';
    if (!guestCart.count()) { setLoading(false); return; }
    ApiService.guestQuote(guestCart.items())
      .catch(async (err) => {
        if (err.response?.status !== 400) throw err;
        await Promise.all(guestCart.items().map(i => ApiService.product(i.productId)
          .catch(e => { if (e.response?.status === 404) guestCart.remove(i.productId); })));
        return guestCart.count() ? ApiService.guestQuote(guestCart.items()) : null;
      })
      .then(q => { setQuote(q); track.beginCheckout(q); })
      .catch(() => toast.error('Failed to load checkout details'))
      .finally(() => setLoading(false));
  }, [guest, toast]);

  useEffect(() => {
    if (!guest || !info) return;
    setOptions({ cashOnDelivery: info.cashOnDelivery, online: info.onlinePayment, testMode: info.paymentTestMode });
    if (!info.cashOnDelivery) setPaymentMethod('ONLINE');
  }, [guest, info]);

  useEffect(() => {
    if (guest || placed.current) return;
    document.title = 'Checkout | Rekha Shopping Mall';
    setLoading(true);
    let saved = null;
    try { saved = JSON.parse(localStorage.getItem(addressKey(currentUser)) || 'null'); } catch { saved = null; }
    const name = [currentUser?.firstName, currentUser?.lastName].filter(Boolean).join(' ');
    setAddr({ ...BLANK, fullName: name, ...(saved || {}) });
    cartMerged().then(() => Promise.all([ApiService.cartQuote(), ApiService.paymentOptions(), ApiService.profile().catch(() => null),
      ApiService.addresses().catch(() => [])]))
      .then(([q, o, profile, book]) => {
        setQuote(q);
        setOptions(o);
        // Without cash on delivery, online payment is the only (and so the chosen) method.
        if (!o.cashOnDelivery) setPaymentMethod('ONLINE');
        setSaved(book);
        if (book.length) {
          // Returning customer: deliver to the address they used last, one tap to change.
          setChosen(book[0].id);
          setAddr(fromSaved(book[0]));
        } else if (profile?.phone && /^\d{10}$/.test(profile.phone)) {
          // Signed in by OTP: the verified mobile number is already known.
          setAddr(a => (a.phone ? a : { ...a, phone: profile.phone }));
        }
        track.beginCheckout(q);
      })
      .catch(() => toast.error('Failed to load checkout details'))
      .finally(() => setLoading(false));
  }, [guest, toast, currentUser]);

  const set = (key) => (e) => {
    let value = key === 'phone' || key === 'pincode' ? e.target.value.replace(/\D/g, '') : e.target.value;
    if (key === 'phone' && value.length > 10) value = value.replace(/^(91|0)/, '').slice(-10);
    setAddr(a => ({ ...a, [key]: value }));
    if (errors[key]) setErrors(prev => ({ ...prev, [key]: '' }));
  };

  // PIN code -> city and state, from India Post's public directory. It fills empty fields and what an earlier PIN code
  // filled in, never what the customer typed. If it does not answer, guests are asked for the city and state.
  const fromPin = useRef({ city: '', state: '' });
  useEffect(() => {
    if (!/^[1-9]\d{5}$/.test(addr.pincode)) { setPinHint(''); return undefined; }
    let current = true;
    const fill = (city, state) => {
      const before = fromPin.current;
      fromPin.current = { city, state };
      setAddr(a => ({ ...a, city: !a.city || a.city === before.city ? city : a.city, state: !a.state || a.state === before.state ? state : a.state }));
    };
    getJson(`https://api.postalpincode.in/pincode/${addr.pincode}`)
      .then(([res]) => {
        if (!current) return;
        const po = res?.Status === 'Success' ? res.PostOffice?.[0] : null;
        const state = matchState(po?.State);
        fill(po?.District || '', state);
        setPinHint(po ? `${po.District}, ${po.State}` : '');
        if (!po?.District || !state) setAskArea(true);
      })
      .catch(() => { if (current) { fill('', ''); setPinHint(''); setAskArea(true); } });
    return () => { current = false; };
  }, [addr.pincode]);

  const fillFromLocation = () => {
    setLocating(true);
    locate()
      .then(found => {
        setAddr(a => ({ ...a, line1: a.line1 || found.line1, line2: found.line2 || a.line2, city: found.city || a.city,
          state: found.state || a.state, pincode: found.pincode || a.pincode }));
        setErrors({});
        const missing = !found.pincode ? 'PIN code' : !found.line1 ? 'house / flat number' : '';
        toast.success(missing ? `Address filled from your location. Please add your ${missing} and check the details.`
          : 'Address filled from your location. Please check the details.');
        document.getElementById(!found.pincode ? 'ck-pincode' : 'ck-line1')?.focus();
      })
      .catch(err => toast.error(err.message || 'Could not find your location'))
      .finally(() => setLocating(false));
  };

  const pickSaved = (s) => { setChosen(s.id); setAddr(fromSaved(s)); setErrors({}); };

  const addNew = () => {
    const name = [currentUser?.firstName, currentUser?.lastName].filter(Boolean).join(' ');
    setChosen(null);
    setAddr({ ...BLANK, fullName: saved[0]?.fullName || name, phone: saved[0]?.phone || '' });
    setErrors({});
  };

  const forget = (s) => {
    ApiService.deleteAddress(s.id)
      .then(() => {
        const rest = saved.filter(x => x.id !== s.id);
        setSaved(rest);
        if (chosen === s.id) { if (rest.length) pickSaved(rest[0]); else addNew(); }
      })
      .catch(() => toast.error('Could not remove this address'));
  };

  const applyCoupon = (e) => {
    e.preventDefault();
    const code = couponInput.trim();
    if (!code) return;
    setCouponBusy(true);
    getQuote(code)
      .then(q => {
        setQuote(q);
        setCoupon(q.couponCode || '');
        toast.success(`Coupon ${q.couponCode} applied`);
      })
      .catch(err => toast.error(err.response?.data?.message || 'Could not apply this code'))
      .finally(() => setCouponBusy(false));
  };

  const removeCoupon = () => {
    setCoupon('');
    setCouponInput('');
    getQuote().then(setQuote).catch(() => {});
  };

  const validate = () => {
    const e = {};
    if (addr.fullName.trim().length < 2) e.fullName = 'Enter the recipient’s name';
    if (!/^[6-9]\d{9}$/.test(addr.phone)) e.phone = 'Enter a valid 10-digit mobile number';
    if (addr.line1.trim().length < 5) e.line1 = 'Enter house number and street';
    if (!/^[1-9]\d{5}$/.test(addr.pincode)) e.pincode = 'Enter a valid 6-digit PIN code';
    if (addr.city.trim().length < 2) e.city = 'Enter the city';
    if (!addr.state) e.state = 'Choose the state';
    if (composeAddress(addr).length > 500) e.line2 = 'Address is too long';
    setErrors(e);
    if (e.city || e.state) setAskArea(true);
    const first = Object.keys(e)[0];
    if (!first) return true;
    if (chosen) setChosen(null); // show the form so the problem can be fixed
    const names = { fullName: 'name', phone: 'mobile number', line1: 'house no. and street', line2: 'address',
      pincode: 'PIN code', city: 'city', state: 'state' };
    toast.error(`Please fill your ${Object.keys(e).map(k => names[k]).join(', ')} before paying`);
    // After the form has rendered (it may have been hidden behind a saved address).
    setTimeout(() => {
      const el = document.getElementById(`ck-${first}`);
      el?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      el?.focus({ preventScroll: true });
    }, 50);
    return false;
  };

  const placeOrder = (e) => {
    e?.preventDefault();
    if (isSubmitting || !validate()) return;
    if (!agreed) {
      setAgreeNeeded(true);
      agreeBox.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      agreeBox.current?.focus();
      toast.error('Please tick the box to confirm the returns policy');
      return;
    }
    setIsSubmitting(true);
    const payload = {
      shippingAddress: composeAddress(addr),
      phoneNumber: addr.phone,
      paymentMethod,
      couponCode: coupon || undefined,
      expectedTotal: quote?.total,
      attribution: currentAttribution(),
    };
    if (guest) Object.assign(payload, { fullName: addr.fullName.trim(), items: guestCart.items() });
    const details = JSON.stringify(payload);
    if (attempt.current.details !== details) attempt.current = { details, key: newKey() };
    const send = guest
      ? ApiService.guestCheckout(payload, attempt.current.key).then(({ session, order }) => {
        placed.current = true;
        startGuestSession(session); // so this browser can pay for the order and see it later
        return order;
      })
      : ApiService.checkout(payload, attempt.current.key);
    send
      .then((order) => {
        placed.current = true;
        // Saved to the account, so it is offered again on any phone or computer.
        if (remember) ApiService.saveAddress({ ...addr, line2: addr.line2.trim() || undefined }).catch(() => {});
        try { localStorage.removeItem(addressKey(currentUser)); } catch { /* storage unavailable */ }
        if (order.paymentMethod === 'ONLINE' && order.paymentStatus === 'PENDING') {
          // The order (and its stock) is held while the customer pays. Paying happens on the order's own page, so a
          // phone that reloads after the UPI app comes back to the right place.
          navigate(`/order/payment/${order.id}`, { replace: true, state: { order, pay: true } });
          return;
        }
        navigate('/order/success', { state: { order } });
      })
      .catch(err => {
        toast.error(err.response?.data?.message || 'Checkout failed');
        // Prices, stock or shipping may have changed: show the customer the current totals.
        getQuote(coupon || undefined).then(setQuote).catch(() => {
          setCoupon('');
          getQuote().then(setQuote).catch(() => {});
        });
        setIsSubmitting(false);
      });
  };

  if (loading) return <Loader message="Loading checkout details..." />;

  const hasItems = quote && quote.lines.length > 0;
  if (!hasItems) {
    return (
      <section className="panel" style={{ textAlign: 'center' }}>
        <h1>Your cart is empty</h1>
        <p>Add a saree to your cart to check out.</p>
        <Link className="btn btn-primary" to="/#products">Shop the collection</Link>
      </section>
    );
  }

  const field = (key, label, props = {}) => (
    <div className={`ck-field ${props.wide ? 'wide' : ''}`}>
      <label htmlFor={`ck-${key}`}>{label}{props.optional && <span className="opt"> (optional)</span>}</label>
      <input id={`ck-${key}`} value={addr[key]} onChange={set(key)} aria-invalid={!!errors[key]}
        aria-describedby={errors[key] ? `ck-${key}-err` : undefined} className={errors[key] ? 'input-invalid' : ''}
        {...props.input} />
      {errors[key] && <span className="field-error" id={`ck-${key}-err`} role="alert">{errors[key]}</span>}
      {key === 'pincode' && pinHint && !errors.pincode && <span className="ck-hint"><i className="bi bi-geo-alt" aria-hidden="true"></i> {pinHint}
        {guest && !askArea && <> · <button type="button" className="text-link" onClick={() => setAskArea(true)}>Change</button></>}</span>}
    </div>
  );

  return (
    <div className="checkout">
      <ol className="ck-steps" aria-label="Checkout progress">
        <li className="done"><Link to="/cart">Cart</Link></li>
        <li className="current" aria-current="step">Delivery &amp; payment</li>
        <li>Confirmation</li>
      </ol>

      <form className="ck-grid" onSubmit={placeOrder} noValidate>
        <div className="ck-main">
          <section className="ck-card" aria-labelledby="ck-addr-title">
            <h2 id="ck-addr-title"><span className="ck-num">1</span> Delivery address</h2>
            {guest && (
              <p className="ck-guest">No account needed. Have one? <Link to="/login" state={{ from: { pathname: '/checkout' } }}>Sign in</Link></p>
            )}
            {saved.length > 0 && (
              <div className="ck-saved" role="radiogroup" aria-label="Saved addresses">
                {saved.map(s => (
                  <div key={s.id} className={`ck-saved-opt ${chosen === s.id ? 'on' : ''}`}>
                    <label>
                      <input type="radio" name="saved-address" checked={chosen === s.id} onChange={() => pickSaved(s)} />
                      <span>
                        <b>{s.fullName}</b> · {s.phone}<br />
                        {s.line1}{s.line2 ? `, ${s.line2}` : ''}<br />
                        {s.city}, {s.state} - {s.pincode}
                      </span>
                    </label>
                    <button type="button" className="ck-forget" onClick={() => forget(s)} aria-label={`Remove address of ${s.fullName}, ${s.pincode}`}>
                      <i className="bi bi-trash" aria-hidden="true"></i>
                    </button>
                  </div>
                ))}
                <label className={`ck-saved-opt ck-saved-new ${chosen === null ? 'on' : ''}`}>
                  <input type="radio" name="saved-address" checked={chosen === null} onChange={addNew} />
                  <span><i className="bi bi-plus-lg" aria-hidden="true"></i> Deliver to a new address</span>
                </label>
              </div>
            )}
            {chosen === null && (<>
            <button type="button" className="btn btn-outline ck-locate" onClick={fillFromLocation} disabled={locating}>
              <i className="bi bi-geo-alt" aria-hidden="true"></i> {locating ? 'Finding your location…' : 'Use my current location'}
            </button>
            <div className="ck-fields">
              {field('fullName', 'Full name', { input: { autoComplete: 'name', maxLength: 80 } })}
              {field('phone', 'Mobile number', { input: { autoComplete: 'tel-national', inputMode: 'numeric', maxLength: 16, placeholder: '10-digit mobile' } })}
              {field('line1', 'House no., building, street', { wide: true, input: { autoComplete: 'address-line1', maxLength: 160 } })}
              {field('line2', 'Area, landmark', { wide: true, optional: true, input: { autoComplete: 'address-line2', maxLength: 160 } })}
              {field('pincode', 'PIN code', { input: { autoComplete: 'postal-code', inputMode: 'numeric', maxLength: 6 } })}
              {(!guest || askArea) && field('city', 'City / district', { input: { autoComplete: 'address-level2', maxLength: 60 } })}
              {(!guest || askArea) && <div className="ck-field wide">
                <label htmlFor="ck-state">State</label>
                <select id="ck-state" value={addr.state} onChange={set('state')} autoComplete="address-level1"
                  aria-invalid={!!errors.state} className={errors.state ? 'input-invalid' : ''}>
                  <option value="">Select state</option>
                  {INDIAN_STATES.map(s => <option key={s} value={s}>{s}</option>)}
                </select>
                {errors.state && <span className="field-error" role="alert">{errors.state}</span>}
              </div>}
            </div>
            <label className="ck-check">
              <input type="checkbox" checked={remember} onChange={e => setRemember(e.target.checked)} />
              Save this address for next time
            </label>
            </>)}
          </section>

          <section className="ck-card" aria-labelledby="ck-pay-title">
            <h2 id="ck-pay-title"><span className="ck-num">2</span> Payment</h2>
            {options.online && !options.cashOnDelivery ? (
              /* Prepaid shop: one secure online payment, no choice to make. */
              <div className="ck-prepaid">
                <div className="ck-prepaid-head">
                  <i className="bi bi-shield-lock" aria-hidden="true"></i>
                  <div>
                    <strong>{options.testMode ? 'Online payment (test mode)' : 'Pay securely online'}</strong>
                    <small>{options.testMode ? 'No payment details are collected and no money moves' : 'Pay now to place your order. Your saree is reserved for you while you pay.'}</small>
                  </div>
                </div>
                <ul className="ck-prepaid-ways" aria-label="Ways to pay">
                  <li><i className="bi bi-phone" aria-hidden="true"></i> UPI</li>
                  <li><i className="bi bi-credit-card" aria-hidden="true"></i> Cards</li>
                  <li><i className="bi bi-bank" aria-hidden="true"></i> Netbanking</li>
                  <li><i className="bi bi-wallet2" aria-hidden="true"></i> Wallets</li>
                </ul>
                <p className="ck-prepaid-note"><i className="bi bi-lock" aria-hidden="true"></i> Payments are processed by Razorpay. We never see or store your card or UPI details.</p>
              </div>
            ) : (
            <div className="ck-pay" role="radiogroup" aria-label="Payment method">
              {options.cashOnDelivery && (
                <label className={`ck-pay-opt ${paymentMethod === 'COD' ? 'on' : ''}`}>
                  <input type="radio" name="pay" value="COD" checked={paymentMethod === 'COD'} onChange={() => setPaymentMethod('COD')} />
                  <i className="bi bi-cash-coin" aria-hidden="true"></i>
                  <span><strong>Cash on delivery</strong><small>Pay the courier when your saree arrives</small></span>
                </label>
              )}
              {options.online && (
                <label className={`ck-pay-opt ${paymentMethod === 'ONLINE' ? 'on' : ''}`}>
                  <input type="radio" name="pay" value="ONLINE" checked={paymentMethod === 'ONLINE'} onChange={() => setPaymentMethod('ONLINE')} />
                  <i className="bi bi-credit-card" aria-hidden="true"></i>
                  <span><strong>{options.testMode ? 'Online payment (test mode)' : 'Pay online'}</strong>
                    <small>{options.testMode ? 'No payment details are collected and no money moves' : 'UPI, cards and netbanking'}</small></span>
                </label>
              )}
            </div>
            )}
            {!options.online && options.cashOnDelivery && <p className="ck-note">Online payment is coming soon.</p>}
            {!options.online && !options.cashOnDelivery && (
              <p className="ck-note" role="alert">Online payment is being set up, so orders can’t be placed on the website just yet. Please message us and we’ll help you order.</p>
            )}
          </section>
        </div>

        <aside className="ck-summary" aria-labelledby="ck-sum-title">
          <h2 id="ck-sum-title">Order summary</h2>
          <ul className="ck-lines">
            {quote.lines.map(line => (
              <li key={line.productId}>
                <span className="ck-thumb"><img src={imageSrc(line.imageUrl, { thumb: true })} alt="" width="56" height="70" /><b>{line.quantity}</b></span>
                <span className="ck-name">{line.name}</span>
                <span>{inr(line.lineNet)}</span>
              </li>
            ))}
          </ul>

          <div className="ck-coupon">
            {coupon ? (
              <div className="coupon-applied">
                <span><i className="bi bi-tag" aria-hidden="true"></i> {coupon} applied</span>
                <button type="button" className="text-link" onClick={removeCoupon}>Remove</button>
              </div>
            ) : (
              <div className="coupon-row">
                <label htmlFor="coupon" className="sr-only">Coupon code</label>
                <input id="coupon" value={couponInput} maxLength={40} autoCapitalize="characters" autoComplete="off"
                  placeholder="Coupon code" onChange={e => setCouponInput(e.target.value)}
                  onKeyDown={e => { if (e.key === 'Enter') applyCoupon(e); }} />
                <button type="button" className="btn btn-outline" disabled={couponBusy || !couponInput.trim()} onClick={applyCoupon}>
                  {couponBusy ? 'Checking…' : 'Apply'}
                </button>
              </div>
            )}
          </div>

          <dl className="ck-totals">
            <div><dt>Subtotal</dt><dd>{inr(quote.subtotal)}</dd></div>
            {Number(quote.discount) > 0 && <div className="save"><dt>Sale savings</dt><dd>−{inr(quote.discount)}</dd></div>}
            {Number(quote.offerDiscount) > 0 && <div className="save"><dt>{quote.offerLabel}</dt><dd>−{inr(quote.offerDiscount)}</dd></div>}
            {Number(quote.couponDiscount) > 0 && <div className="save"><dt>Coupon {quote.couponCode}</dt><dd>−{inr(quote.couponDiscount)}</dd></div>}
            <div><dt>Shipping</dt><dd>{Number(quote.shipping) === 0 ? 'Free' : inr(quote.shipping)}</dd></div>
            <div className="grand"><dt>Total payable</dt><dd>{inr(quote.total)}</dd></div>
          </dl>

          <label className={`policy-accept ${agreeNeeded && !agreed ? 'need' : ''}`}>
            <input type="checkbox" ref={agreeBox} checked={agreed} onChange={e => { setAgreed(e.target.checked); setAgreeNeeded(false); }}
              aria-describedby="ck-final-sale" aria-invalid={agreeNeeded && !agreed} />
            <span id="ck-final-sale">I understand that a <strong>damaged or wrong saree is replaced</strong> when I send an unboxing video within 24 hours of delivery, and that there are no other returns, exchanges or refunds. <Link to="/shipping#returns" target="_blank">Read the policy</Link></span>
          </label>
          <button type="submit" className="btn btn-primary ck-place" disabled={isSubmitting || !canPay}>
            {isSubmitting ? (paymentMethod === 'ONLINE' ? 'Opening payment…' : 'Placing order…') : `${paymentMethod === 'ONLINE' ? 'Pay' : 'Place order'} · ${inr(quote.total)}`}
          </button>
          <ul className="ck-trust">
            <li><i className="bi bi-shield-check" aria-hidden="true"></i> Prices and stock are confirmed by our server when you order</li>
            <li><i className="bi bi-info-circle" aria-hidden="true"></i> {REPLACE_PROMISE}</li>
          </ul>
        </aside>

        <div className="ck-mobilebar">
          <div><small>Total</small><strong>{inr(quote.total)}</strong></div>
          <button type="submit" className="btn btn-primary" disabled={isSubmitting || !canPay}>
            {isSubmitting ? (paymentMethod === 'ONLINE' ? 'Opening payment…' : 'Placing…') : (paymentMethod === 'ONLINE' ? 'Pay now' : 'Place order')}
          </button>
        </div>
      </form>
    </div>
  );
}
