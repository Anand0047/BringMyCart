import { X } from 'lucide-react';
import type { PriceComparison } from '../api/types';

const names: Record<string, string> = { AMAZON: 'Amazon India', FLIPKART: 'Flipkart', MYNTRA: 'Myntra', CROMA: 'Croma' };
const statusText: Record<string, string> = {
  AVAILABLE: 'Price available', OUT_OF_STOCK: 'Out of stock', PRODUCT_NOT_FOUND: 'No exact product match',
  UNABLE_TO_VERIFY_EXACT_MATCH: 'Unable to verify an exact product and variant match',
  CREDIT_BUDGET_EXHAUSTED: 'Comparison credit budget reached',
  TEMPORARILY_UNAVAILABLE: 'Temporarily unavailable', NOT_CONFIGURED: 'Integration not configured'
};

export function PriceComparisonDialog({ comparison, onClose }: { comparison: PriceComparison; onClose(): void }) {
  const money = (value: number | null, currency: string | null) => value === null ? '—' : new Intl.NumberFormat('en-IN', { style: 'currency', currency: currency ?? comparison.currency, maximumFractionDigits: 2 }).format(value);
  return <div className="fixed inset-0 z-50 grid place-items-center bg-slate-950/50 p-4" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget) onClose(); }}>
    <section role="dialog" aria-modal="true" aria-labelledby="comparison-title" className="max-h-[85vh] w-full max-w-2xl overflow-auto rounded-2xl bg-white p-5 shadow-2xl">
      <div className="flex items-start justify-between gap-4"><div><p className="text-xs font-bold uppercase tracking-widest text-sky-700">Live comparison</p><h2 id="comparison-title" className="mt-1 text-xl font-bold text-slate-900">{comparison.productName ?? 'Saved product'}</h2>{comparison.variantLabel && <p className="mt-1 text-sm text-slate-600">Variant: {comparison.variantLabel}</p>}</div><button type="button" onClick={onClose} aria-label="Close comparison" className="rounded-lg p-2 hover:bg-slate-100"><X size={18} /></button></div>
      {comparison.lowestPrice !== null && <p className="mt-4 rounded-lg bg-emerald-50 p-3 text-sm font-semibold text-emerald-800">Lowest available price: {money(comparison.lowestPrice, comparison.currency)} at {names[comparison.lowestPriceRetailer ?? ''] ?? comparison.lowestPriceRetailer}</p>}
      <ul className="mt-4 divide-y divide-slate-100">{comparison.results.map((result) => <li key={result.retailer} className="flex flex-wrap items-center justify-between gap-3 py-3">
        <div><p className="font-semibold text-slate-900">{names[result.retailer] ?? result.retailer}</p><p className="text-sm text-slate-500">{result.status === 'AVAILABLE' ? result.availability : statusText[result.status]}</p>{result.priceFetchedAt && <p className="mt-1 text-xs text-slate-500">Checked {new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(result.priceFetchedAt))}</p>}</div>
        <div className="text-right">{result.status === 'AVAILABLE' && <p className="font-bold">{money(result.currentPrice, result.currency)}</p>}{result.productUrl && <a className="text-sm font-semibold text-sky-700 underline" href={result.productUrl} target="_blank" rel="noreferrer">Open retailer page</a>}</div>
      </li>)}</ul>
      <p className="mt-3 text-xs text-slate-500">Only exact identified products are eligible. Prices are observed at the time shown and may change.</p>
    </section>
  </div>;
}
