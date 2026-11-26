// Відображення чисел в інтерфейсі за українськими правилами: «4 529 916»,
// «1,0061». Рядки, які бекенд віддає для звіту (priceUah тощо), не міняємо —
// вони йдуть назад у PDF як є.

const formatters = new Map();

export function formatNumber(value, digits = 0) {
  if (!Number.isFinite(value)) return '—';
  if (!formatters.has(digits)) {
    formatters.set(digits, new Intl.NumberFormat('uk-UA', {
      minimumFractionDigits: digits,
      maximumFractionDigits: digits,
    }));
  }
  return formatters.get(digits).format(value);
}

/** Число з рядка бекенду на кшталт «4,529,916.00 ₴» чи «$99,449» (Locale.US). */
export function parseMoney(text) {
  if (typeof text !== 'string') return null;
  const value = parseFloat(text.replace(/[^0-9.]/g, ''));
  return Number.isFinite(value) ? value : null;
}

/** Підпис місця ділянки; за ним же «Готові звіти» знаходять звіт для поточної ділянки. */
export const placeLabel = (lat, lon) => `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
