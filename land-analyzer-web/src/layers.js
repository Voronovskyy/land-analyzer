// Картографічні шари звіту: назва, короткий підпис, джерело мініатюри і
// відповідний шар основної карти (змінна в Leaflet-HTML від MapHtmlBuilder).
//
// Мініатюра — один тайл із того самого сервера, з якого шар іде у звіт
// (StaticMapService). Зум підібрано так, щоб дані були в усіх регіонах:
// ESRI Hillshade, наприклад, має дані до z16 біля Львова, але лише до z13
// у Києві й Карпатах, а вище віддає заглушку «Map data not yet available».

export const LAYERS = [
  {
    key: 'SCHEME',
    label: 'Схема',
    hint: 'дороги, будівлі, межі',
    info: 'Топографічна схема з OpenStreetMap. У звіті — аналіз інфраструктури та карта транспортної доступності.',
    tile: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
    zoom: 16,
    mapKey: 'osm',
  },
  {
    key: 'SATELLITE',
    label: 'Супутник',
    hint: 'знімок і зміни на ділянці',
    info: 'Супутниковий знімок ESRI. У звіті — ретроспективний аналіз змін на ділянці.',
    tile: 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}',
    zoom: 16,
    mapKey: 'satellite',
  },
  {
    key: 'TERRAIN',
    label: 'Рельєф',
    hint: 'горизонталі, перепади висот',
    info: 'Топографічна карта рельєфу ESRI. У звіті — висоти кутів ділянки та клас рельєфу.',
    tile: 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/{z}/{y}/{x}',
    zoom: 15,
    mapKey: 'terrainGroup',
  },
  {
    key: 'DEM',
    label: 'Модель висот',
    hint: 'висоти, ризик підтоплення',
    info: 'Цифрова модель висот (OpenTopoMap). У звіті — ризик підтоплення за абсолютною висотою.',
    tile: 'https://tile.opentopomap.org/{z}/{x}/{y}.png',
    zoom: 15,
    mapKey: 'demLayer',
  },
  {
    key: 'NDVI',
    label: 'Рослинність',
    hint: 'NDVI, агроклімат',
    info: 'Знімок Sentinel-2 (EOX). У звіті — агрокліматичний індекс і рекомендовані культури.',
    tile: 'https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2020_3857/default/g/{z}/{y}/{x}.jpg',
    zoom: 14,
    mapKey: 'ndviLayer',
  },
  {
    key: 'SLOPE',
    label: 'Ухил',
    hint: 'схили, ризик ерозії',
    info: 'Відмивка рельєфу ESRI Hillshade. У звіті — придатність за ухилом і ризик ерозії.',
    tile: 'https://server.arcgisonline.com/ArcGIS/rest/services/Elevation/World_Hillshade/MapServer/tile/{z}/{y}/{x}',
    // На z13 рівнина виходить майже суцільно світлою і схожа на незавантажений
    // тайл; на z12 у кадр потрапляють долини й схили.
    zoom: 12,
    // Hillshade ESRI навмисно блідий (його кладуть поверх інших карт): білі
    // рівнини лишаються світлими, а лінії рельєфу стають помітними. Лише мініатюра.
    thumbFilter: 'brightness(0.72) contrast(2.2)',
    mapKey: 'slopeLayer',
  },
];

/**
 * Тайл шару, що містить точку, і положення точки всередині нього (0..1).
 * Положення потрібне, щоб обрізати мініатюру навколо ділянки й поставити
 * на ній позначку.
 */
export function tileThumb(layer, lat, lon) {
  const n = 2 ** layer.zoom;
  const rad = (lat * Math.PI) / 180;
  const fx = ((lon + 180) / 360) * n;
  const fy = ((1 - Math.log(Math.tan(rad) + 1 / Math.cos(rad)) / Math.PI) / 2) * n;
  const x = Math.floor(fx);
  const y = Math.floor(fy);
  return {
    src: layer.tile.replace('{z}', layer.zoom).replace('{x}', x).replace('{y}', y),
    fx: fx - x,
    fy: fy - y,
  };
}

/**
 * Приблизна кількість сторінок: обкладинка, паспорт (з реальними даними
 * зазвичай дві сторінки), підсумок і по сторінці на шар. Звірено зі
 * згенерованими звітами: без шарів — 4, зі схемою — 5.
 */
export const estimatePages = (layerCount) => 4 + layerCount;
