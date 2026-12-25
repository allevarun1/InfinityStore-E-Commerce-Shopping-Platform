// Delivery and payment rules come from the server (store info), so the site never promises what the shop doesn't offer.

/** Orders above this ship free; null when the shop has no free shipping. */
export const freeShippingFrom = (info) => {
  const t = Number(info?.freeShippingThreshold);
  return t > 0 ? t : null;
};

/** Delivery for an order of this amount, as the server will charge it (free only strictly above the threshold). */
export const deliveryCharge = (info, amount) => {
  const free = freeShippingFrom(info);
  return free && amount > free ? 0 : Number(info?.shippingFee || 0);
};

/** True when customers can pay cash to the courier. */
export const codOffered = (info) => !!info?.cashOnDelivery;

/** What the shop promises when something goes wrong. Shown on saree pages, checkout and the policy page. */
export const REPLACE_PROMISE = 'Damaged or wrong saree? Send us an unboxing video within 24 hours of delivery and we’ll replace it.';
export const RETURNS_POINTS = [
  REPLACE_PROMISE,
  'Please start recording before you open the parcel, and send us the video on WhatsApp with your order number.',
  'We do not take returns, exchanges or give refunds for any other reason, such as a change of mind. This applies to every saree, including sale and coupon prices.',
  'Please check the photos, colour, fabric and price before you pay. Message us before ordering if you have any question.',
  'Handwoven sarees may show small variations in weave or colour. These are marks of craftsmanship, not defects.',
  'You can cancel an order only while it is still waiting for payment.',
];
