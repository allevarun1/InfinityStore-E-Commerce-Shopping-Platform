import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { ApiService } from '../services/api';
import { useAuth } from '../contexts/AuthContext';
import { useStore } from '../contexts/StoreContext';
import { inr } from '../lib/format';
import { payForOrder, PaymentDismissed, PaymentUnconfirmed } from '../lib/razorpay';
import { expectPayment, track } from '../lib/analytics';
import { whatsappLink } from '../lib/whatsapp';
import { Loader } from './Loader';
import { OrderItems, OrderTotals } from './OrderViews';

const POLL_MS = 4000;
const POLL_FOR_MS = 5 * 60 * 1000;
const waitingForPayment = (o) => o?.paymentMethod === 'ONLINE' && o.paymentStatus === 'PENDING' && o.status === 'PENDING';

/**
 * Pays for one order. The page has the order's own address, so it survives a reload: whatever happened in the UPI app, it
 * asks the server what is true and either moves on to the confirmation or offers to try again.
 */
export function OrderPayment() {
  const { id } = useParams();
  const { state } = useLocation();
  const navigate = useNavigate();
  const { currentUser } = useAuth();
  const { info } = useStore();
  const [order, setOrder] = useState(null);
  const [failed, setFailed] = useState(false);
  const [phase, setPhase] = useState('checking'); // checking | paying | confirming | idle
  const [problem, setProblem] = useState('');
  const closeWindow = useRef(null);
  const done = useRef(false);
  const begun = useRef(false);

  const settle = useCallback((fresh) => {
    if (done.current) return;
    setOrder(fresh);
    if (fresh.paymentStatus !== 'PAID') return;
    done.current = true;
    closeWindow.current?.();
    track.purchase(fresh);
    navigate('/order/success', { replace: true, state: { order: fresh } });
  }, [navigate]);

  /** Asks Razorpay through our server; if that is not possible, what the server knows is the next best answer. */
  const check = useCallback(() => ApiService.checkPayment(id).catch(() => ApiService.order(id)).then((fresh) => { settle(fresh); return fresh; }), [id, settle]);

  const pay = useCallback((target) => {
    setProblem('');
    setPhase('paying');
    expectPayment(target);
    const name = target.shippingAddress?.split('\n')[0] || '';
    return payForOrder(target, { name, email: currentUser?.email, phone: target.phoneNumber }, (close) => { closeWindow.current = close; })
      .then(settle)
      .catch((err) => {
        closeWindow.current = null;
        if (done.current) return undefined;
        if (err instanceof PaymentUnconfirmed) { setPhase('confirming'); return undefined; }
        // Closed or failed: the UPI app may still have gone through, so look before offering to pay again.
        setPhase('checking');
        if (!(err instanceof PaymentDismissed)) setProblem(err.response?.data?.message || err.message || '');
        return check().catch(() => {}).finally(() => { if (!done.current) setPhase('idle'); });
      });
  }, [check, currentUser, settle]);

  useEffect(() => {
    document.title = 'Payment | Rekha Shopping Mall';
    if (begun.current) return;
    begun.current = true;
    if (state?.pay && state.order) {
      // Straight from checkout or "Pay now". Forgotten at once, so a reload checks the payment instead of paying again.
      navigate(`/order/payment/${id}`, { replace: true, state: null });
      setOrder(state.order);
      pay(state.order);
      return;
    }
    check().catch(() => setFailed(true)).finally(() => { if (!done.current) setPhase('idle'); });
  }, [check, id, navigate, pay, state]);

  // While the payment is open, and when the customer comes back from the UPI app: has the money arrived?
  const unpaid = waitingForPayment(order);
  useEffect(() => {
    if (!unpaid) return undefined;
    const from = Date.now();
    const poll = setInterval(() => {
      if (document.visibilityState === 'visible' && Date.now() - from < POLL_FOR_MS) ApiService.order(id).then(settle).catch(() => {});
    }, POLL_MS);
    const onBack = () => { if (document.visibilityState === 'visible') check().catch(() => {}); };
    document.addEventListener('visibilitychange', onBack);
    return () => { clearInterval(poll); document.removeEventListener('visibilitychange', onBack); };
  }, [check, id, settle, unpaid]);

  if (failed) {
    return (
      <section className="panel" style={{ textAlign: 'center' }}>
        <h1>We couldn’t load this order</h1>
        <p>Please check your internet and try again.</p>
        <button type="button" className="btn btn-primary" onClick={() => window.location.reload()}>Try again</button>
      </section>
    );
  }
  if (!order) return <Loader message="Checking your payment..." />;

  const help = info?.whatsappNumber && (
    <a className="btn btn-outline" target="_blank" rel="noopener noreferrer"
      href={whatsappLink(info.whatsappNumber, `Hi Rekha Shopping Mall, I need help paying for my order ${order.trackingNumber}`)}>
      <i className="bi bi-whatsapp" aria-hidden="true"></i> Get help on WhatsApp
    </a>
  );
  const busy = phase === 'paying' || phase === 'checking';

  return (
    <div className="pay-page">
      <section className="ck-card" aria-live="polite">
        {!unpaid ? (
          <>
            <h1>{order.paymentStatus === 'REFUNDED' ? 'This payment was refunded' : 'This order was not paid in time'}</h1>
            <p>{order.paymentStatus === 'REFUNDED' ? 'The order had already closed, so the full amount goes back to the account you paid from.'
              : 'Unpaid orders close after 45 minutes and the saree goes back on sale. You can order it again if it is still available.'}</p>
            <div className="pay-actions">
              <Link className="btn btn-primary" to="/#products">Shop the collection</Link>
              {help}
            </div>
          </>
        ) : phase === 'confirming' ? (
          <>
            <h1>We’re confirming your payment</h1>
            <p>Razorpay has taken your payment and we are waiting for the confirmation. Please don’t pay again. This page updates by itself.</p>
            <div className="pay-actions"><Link className="btn btn-outline" to="/orders">Your orders</Link>{help}</div>
          </>
        ) : busy ? (
          <>
            <h1>{phase === 'paying' ? 'Waiting for your payment' : 'Checking your payment…'}</h1>
            <p>{phase === 'paying' ? 'Finish paying in the payment window. This page updates by itself once the payment arrives.' : 'One moment please.'}</p>
          </>
        ) : (
          <>
            <h1>Payment not completed</h1>
            <p>{problem || 'We have not received a payment for this order yet.'} Your saree is kept for you for 45 minutes from when you ordered.</p>
            <p className="muted">If money has already left your account, please don’t pay again: this page updates by itself once the payment arrives.</p>
            <div className="pay-actions">
              <button type="button" className="btn btn-primary" onClick={() => pay({ ...order, payment: undefined })}>
                Try again · {inr(order.totalPrice)}
              </button>
              {help}
            </div>
          </>
        )}
      </section>
      <aside className="ck-summary" aria-labelledby="pay-sum">
        <h2 id="pay-sum">Order {order.trackingNumber}</h2>
        <OrderItems order={order} />
        <OrderTotals order={order} />
        <Link className="text-link" to="/orders">See your orders</Link>
      </aside>
    </div>
  );
}
