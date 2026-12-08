const field = (id) => document.getElementById(id);
const form = field('scenario');
const shock = field('shock');
const status = field('status');
const report = field('report');
const runButton = form.querySelector('button[type="submit"]');
const download = field('download');
let scenarios = [];
let current;

function make(tag, text, kind) {
  const element = document.createElement(tag);
  if (text !== undefined) element.textContent = text;
  if (kind) element.className = kind;
  return element;
}

function money(raw, currency) {
  const value = BigInt(raw);
  const absolute = value < 0n ? -value : value;
  const cents = String(absolute % 100n).padStart(2, '0');
  const formatter = new Intl.NumberFormat('en-US', { style: 'currency', currency });
  const formatted = formatter.formatToParts(absolute / 100n)
    .map((part) => part.type === 'fraction' ? cents : part.value).join('');
  return (value < 0n ? '−' : '') + formatted;
}

function tone(raw) {
  const value = BigInt(raw);
  return value < 0n ? 'loss' : value > 0n ? 'gain' : '';
}

function message(text, bad = false) {
  status.textContent = text;
  status.dataset.error = String(bad);
}

async function getJson(url) {
  const response = await fetch(url);
  const data = await response.json();
  if (!response.ok) throw new Error(data.error || 'The valuation service rejected this scenario.');
  return data;
}

function render(data) {
  const { baseCurrency, totals, positions } = data;
  const usd = (raw) => money(raw, baseCurrency);
  field('totals').replaceChildren(...Object.entries({
    'Baseline value': totals.baselineMinor,
    'Stressed value': totals.stressedMinor,
    'Net change': totals.totalDeltaMinor,
  }).map(([name, amount]) => {
    const card = make('article', undefined, 'metric');
    card.append(make('span', name), make('strong', usd(amount), name === 'Net change' ? tone(amount) : ''));
    return card;
  }));

  const magnitude = (raw) => BigInt(raw) < 0n ? -BigInt(raw) : BigInt(raw);
  const max = positions.reduce((largest, position) => {
    const amount = magnitude(position.values.totalDeltaMinor);
    return amount > largest ? amount : largest;
  }, 1n);
  field('chart').replaceChildren(...positions.slice()
    .sort((a, b) => {
      const difference = magnitude(b.values.totalDeltaMinor) - magnitude(a.values.totalDeltaMinor);
      return difference > 0n ? 1 : difference < 0n ? -1 : a.asset.localeCompare(b.asset);
    }).map((position) => {
      const net = position.values.totalDeltaMinor;
      const width = Number(magnitude(net) * 5000n / max) / 100;
      const entry = make('div', undefined, 'impact');
      const figure = make('div', undefined, 'track');
      figure.setAttribute('aria-hidden', 'true');
      const bar = make('span', undefined, tone(net));
      bar.style.left = (BigInt(net) < 0n ? 50 - width : 50) + '%';
      bar.style.width = width + '%';
      figure.append(bar);
      entry.append(make('span', position.asset), figure, make('strong', usd(net), tone(net)));
      return entry;
    }));

  field('attribution').replaceChildren(...Object.entries({
    'Price moves': totals.marketDeltaMinor,
    'Currency moves': totals.currencyDeltaMinor,
    'Total change': totals.totalDeltaMinor,
  }).map(([label, amount]) => {
    const row = make('div');
    row.append(make('dt', label), make('dd', usd(amount), tone(amount)));
    return row;
  }));

  field('positions').replaceChildren(...positions.map((position) => {
    const row = make('tr');
    const name = make('th', position.asset + ' · ' + position.currency);
    name.scope = 'row';
    const { baselineMinor, stressedMinor, marketDeltaMinor, currencyDeltaMinor, totalDeltaMinor } = position.values;
    row.append(name, make('td', String(position.units)), make('td', position.priceShockBps + ' bp'),
      make('td', position.fxShockBps + ' bp'), make('td', usd(baselineMinor)), make('td', usd(stressedMinor)),
      make('td', usd(marketDeltaMinor), tone(marketDeltaMinor)),
      make('td', usd(currencyDeltaMinor), tone(currencyDeltaMinor)),
      make('td', usd(totalDeltaMinor), tone(totalDeltaMinor)));
    return row;
  }));
  field('currency-note').textContent = 'Valuations and changes are shown in ' + baseCurrency + '.';
  report.hidden = false;
  const reconciled = BigInt(totals.marketDeltaMinor) + BigInt(totals.currencyDeltaMinor) === BigInt(totals.totalDeltaMinor);
  const details = scenarios.find(({ id }) => id === data.scenario)?.description || '';
  message(reconciled ? details + ' Price and currency effects reconcile.' : 'Valuation change does not reconcile.', !reconciled);
}

async function replay() {
  if (!shock.value) return;
  runButton.disabled = shock.disabled = download.disabled = true;
  report.setAttribute('aria-busy', 'true');
  message('Repricing the portfolio…');
  try {
    const data = await getJson('/api/compare?scenario=' + encodeURIComponent(shock.value));
    render(data);
    current = data;
  } catch (error) {
    message(error.message + (report.hidden ? '' : ' Showing the previous report.'), true);
  } finally {
    runButton.disabled = shock.disabled = false;
    download.disabled = !current;
    report.setAttribute('aria-busy', 'false');
  }
}

async function load() {
  runButton.disabled = shock.disabled = true;
  try {
    ({ scenarios } = await getJson('/api/scenarios'));
    shock.replaceChildren(...scenarios.map(({ label, id }) => new Option(label, id)));
    if (scenarios.some(({ id }) => id === 'combined')) shock.value = 'combined';
    await replay();
  } catch (error) {
    message(error.message, true);
  }
}

form.addEventListener('submit', (event) => {
  event.preventDefault();
  replay();
});
download.addEventListener('click', () => {
  if (current) window.location.href = '/api/download?scenario=' + encodeURIComponent(current.scenario);
});
load();
