import { activePrice, inrCompact } from './money.js';

export const whatsappLink = (number, text) =>
  `https://wa.me/${number}${text ? `?text=${encodeURIComponent(text)}` : ''}`;

/** The message typed for a shopper who asks about a saree. They only add their PIN code and press send. */
export function productMessage(product, origin) {
  return [
    'Hi Rekha Shopping Mall, I want this saree:',
    product.name,
    // The owner's own code; a saree without one is identified by its number in the shop.
    `Code: ${product.sku || product.id}`,
    `Price: ${inrCompact(activePrice(product))}`,
    `${origin}/products/${product.id}`, // a clean link: no ad tags, nothing about the visitor
    '',
    'Naa PIN code: ',
  ].join('\n');
}
