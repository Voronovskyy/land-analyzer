// Ваги чинників КП: важливість кожного чинника за шкалою 0–10.
// Ключі мають збігатися з SuitabilityWeights.KEYS на бекенді.
// Колір іде за чинником, а не за його вагою: слоти --series-N у фіксованому
// порядку (див. App.css), тож перемикання профілю не перефарбовує смужку.

export const FACTORS = [
  {
    key: 'relief',
    label: 'Рельєф / висота',
    short: 'Рельєф',
    color: 'var(--series-1)',
    info: 'Висота центру ділянки над рівнем моря. Найкраще 100–500 м; нижче 100 м зростає ризик підтоплення.',
  },
  {
    key: 'transport',
    label: 'Транспорт',
    short: 'Транспорт',
    color: 'var(--series-2)',
    info: 'Відстань до найближчої автодороги в радіусі 1 км (OpenStreetMap).',
  },
  {
    key: 'power',
    label: 'Електромережі',
    short: 'Електрика',
    color: 'var(--series-3)',
    info: 'Чи є ЛЕП або опори в радіусі 500 м (OpenStreetMap).',
  },
  {
    key: 'water',
    label: 'Водні ресурси',
    short: 'Вода',
    color: 'var(--series-4)',
    info: 'Відстань до річки, ручаю чи каналу в радіусі 1,5 км. Ближче 80 м — ризик підтоплення.',
  },
  {
    key: 'ecology',
    label: 'Екологічні ризики',
    short: 'Екологія',
    color: 'var(--series-5)',
    info: 'Кладовища, промзони й залізничні станції в радіусі 100 м знижують оцінку.',
  },
  {
    key: 'climate',
    label: 'Клімат',
    short: 'Клімат',
    color: 'var(--series-6)',
    info: 'Річні опади й температурні екстремуми за минулий рік (Open-Meteo).',
  },
];

export const MAX_IMPORTANCE = 10;

// Запасний профіль на випадок, якщо список із сервера не завантажився.
// Значення ті самі, що SuitabilityWeights.STANDARD.
export const STANDARD_WEIGHTS = { relief: 3, transport: 4, power: 3, water: 2, ecology: 4, climate: 4 };
export const FALLBACK_PRESETS = [{ id: 'STANDARD', name: 'Стандартний', importance: STANDARD_WEIGHTS }];
export const CUSTOM_PROFILE_NAME = 'Власні ваги';

const STORAGE_KEY = 'landAnalyzer.weights';

export const totalImportance = (weights) =>
  FACTORS.reduce((sum, f) => sum + weights[f.key], 0);

/** Частка чинника у відсотках; одне округлення для смужки, легенди й повзунків. */
export const sharePercent = (weights, key) => {
  const total = totalImportance(weights);
  return total > 0 ? Math.round((weights[key] / total) * 100) : 0;
};

export const sameWeights = (a, b) => FACTORS.every(f => a[f.key] === b[f.key]);

export const pickFactors = (w) => Object.fromEntries(FACTORS.map(f => [f.key, w[f.key]]));

/** Назва профілю, з яким збігаються ваги, або «Власні ваги». */
export const profileName = (weights, presets) =>
  presets.find(p => sameWeights(p.importance, weights))?.name ?? CUSTOM_PROFILE_NAME;

/** Назва профілю за id із відповіді сервера (CUSTOM — власні ваги). */
export const presetNameById = (id, presets) =>
  id === 'CUSTOM' ? CUSTOM_PROFILE_NAME : presets.find(p => p.id === id)?.name ?? null;

/** Останні ваги з браузера; стандартні, якщо збереженого немає або воно зіпсоване. */
export function loadSavedWeights() {
  try {
    const saved = JSON.parse(localStorage.getItem(STORAGE_KEY));
    const valid = saved && FACTORS.every(f =>
      Number.isInteger(saved[f.key]) && saved[f.key] >= 0 && saved[f.key] <= MAX_IMPORTANCE);
    return valid && totalImportance(saved) > 0 ? pickFactors(saved) : { ...STANDARD_WEIGHTS };
  } catch {
    return { ...STANDARD_WEIGHTS };
  }
}

export function saveWeights(weights) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(weights));
  } catch {
    // Приватний режим або заблоковане сховище — ваги просто не запам'ятаються.
  }
}
