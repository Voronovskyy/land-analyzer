// Ваги чинників КП: важливість кожного чинника за шкалою 0–10.
// Ключі мають збігатися з SuitabilityWeights.KEYS на бекенді.

export const FACTORS = [
  {
    key: 'relief',
    label: 'Рельєф / висота',
    info: 'Висота центру ділянки над рівнем моря. Найкраще 100–500 м; нижче 100 м зростає ризик підтоплення.',
  },
  {
    key: 'transport',
    label: 'Транспорт',
    info: 'Відстань до найближчої автодороги в радіусі 1 км (OpenStreetMap).',
  },
  {
    key: 'power',
    label: 'Електромережі',
    info: 'Чи є ЛЕП або опори в радіусі 500 м (OpenStreetMap).',
  },
  {
    key: 'water',
    label: 'Водні ресурси',
    info: 'Відстань до річки, ручаю чи каналу в радіусі 1,5 км. Ближче 80 м — ризик підтоплення.',
  },
  {
    key: 'ecology',
    label: 'Екологічні ризики',
    info: 'Кладовища, промзони й залізничні станції в радіусі 100 м знижують оцінку.',
  },
  {
    key: 'climate',
    label: 'Клімат',
    info: 'Річні опади й температурні екстремуми за минулий рік (Open-Meteo).',
  },
];

export const MAX_IMPORTANCE = 10;

// Запасний профіль на випадок, якщо список із сервера не завантажився.
// Значення ті самі, що SuitabilityWeights.STANDARD.
export const STANDARD_WEIGHTS = { relief: 3, transport: 4, power: 3, water: 2, ecology: 4, climate: 4 };

const STORAGE_KEY = 'landAnalyzer.weights';

export const totalImportance = (weights) =>
  FACTORS.reduce((sum, f) => sum + weights[f.key], 0);

export const sameWeights = (a, b) => FACTORS.every(f => a[f.key] === b[f.key]);

export const pickFactors = (w) => Object.fromEntries(FACTORS.map(f => [f.key, w[f.key]]));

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
