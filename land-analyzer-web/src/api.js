import axios from 'axios';

const BASE = (import.meta.env.VITE_API_URL || 'http://localhost:8080') + '/api';

export const searchPlot = (query) =>
  axios.post(`${BASE}/search`, { query }).then(r => r.data);

export const getWeightPresets = () =>
  axios.get(`${BASE}/weight-presets`).then(r => r.data);

export const getMapHtml = (data) =>
  axios.post(`${BASE}/map`, data, { responseType: 'text' }).then(r => r.data);

/**
 * Генерує звіт. Разом із PDF бекенд віддає в заголовках КП, профіль ваг і
 * кількість сторінок — для «Готових звітів». Якщо заголовка немає (старий
 * бекенд), відповідне поле — null.
 */
export const generateReport = async (request) => {
  const response = await axios.post(`${BASE}/report`, request, {
    responseType: 'blob',
    // Сервер сам обмежений report.budget.seconds (150 с) плюс складання
    // PDF, тож тут лишаємо запас: клієнт більше не має здаватись раніше,
    // ніж бекенд встигне віддати звіт із тим, що зібралось.
    timeout: 240000,
  });
  const suitability = parseFloat(response.headers['x-suitability']);
  const pages = parseInt(response.headers['x-report-pages'], 10);
  return {
    blob: new Blob([response.data], { type: 'application/pdf' }),
    suitability: Number.isFinite(suitability) ? suitability : null,
    profileId: response.headers['x-weights-profile'] ?? null,
    pages: Number.isFinite(pages) ? pages : null,
  };
};

export function downloadUrl(url, filename) {
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
}
