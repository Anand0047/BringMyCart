import { LoaderCircle, PackageOpen } from 'lucide-react';
import axios from 'axios';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { errorMessage } from '../api/client';
import { savedProductsApi } from '../api/savedProductsApi';
import type { PageResponse, SavedProduct } from '../api/types';
import type { ApiError } from '../api/types';
import type { PriceComparison } from '../api/types';
import type { SavedProductFilters } from '../api/savedProductsApi';
import { AppLayout } from '../components/AppLayout';
import { ProductCard } from '../components/ProductCard';
import { SaveProductForm } from '../components/SaveProductForm';
import { PriceComparisonDialog } from '../components/PriceComparisonDialog';

export function DashboardPage() {
  const [page, setPage] = useState<PageResponse<SavedProduct> | null>(null);
  const [pageNumber, setPageNumber] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [filters, setFilters] = useState<SavedProductFilters>({ sort: 'RECENT' });
  const [comparison, setComparison] = useState<PriceComparison | null>(null);
  const [comparingId, setComparingId] = useState<string | null>(null);
  const requestSequence = useRef(0);

  const load = useCallback(async (requestedPage = pageNumber, quiet = false) => {
    const sequence = ++requestSequence.current;
    if (!quiet) setLoading(true);
    try { const result = await savedProductsApi.list(requestedPage, filters); if (sequence === requestSequence.current) { setPage(result); setError(null); } }
    catch (exception) { if (sequence === requestSequence.current) { setPage(null); setError(errorMessage(exception, 'Unable to load your saved products.')); } }
    finally { if (sequence === requestSequence.current) setLoading(false); }
  }, [pageNumber, filters]);

  useEffect(() => { void load(pageNumber); }, [load, pageNumber]);

  const needsPolling = useMemo(() => page?.content.some((product) => product.enrichmentStatus === 'PENDING' || product.enrichmentStatus === 'PROCESSING') ?? false, [page]);
  useEffect(() => {
    if (!needsPolling) return;
    const timer = window.setInterval(() => { void load(pageNumber, true); }, 10_000);
    return () => window.clearInterval(timer);
  }, [load, needsPolling, pageNumber]);

  async function save(url: string): Promise<boolean> {
    try {
      await savedProductsApi.save(url);
      setNotice('Product saved. Metadata is being retrieved in the background.');
      setError(null);
      setPageNumber(0);
      await load(0, true);
      return true;
    } catch (exception) {
      if (axios.isAxiosError<ApiError>(exception) && exception.response?.status === 409
        && exception.response.data?.code === 'duplicate_saved_product') {
        setError(null);
        setNotice('This product is already in your saved products.');
        setPageNumber(0);
        await load(0, true);
        return true;
      }
      setError(errorMessage(exception, 'Unable to save this product.'));
      return false;
    }
  }

  async function refresh(product: SavedProduct) {
    setBusyId(product.id);
    try {
      await savedProductsApi.refresh(product.id);
      setNotice('Metadata refresh started.');
      await load(pageNumber, true);
    } catch (exception) { setError(errorMessage(exception, 'Unable to refresh this product.')); }
    finally { setBusyId(null); }
  }

  async function remove(product: SavedProduct) {
    if (!window.confirm(`Remove ${product.title ?? 'this product'} from your saved products?`)) return;
    setBusyId(product.id);
    try {
      await savedProductsApi.remove(product.id);
      setNotice('Product removed.');
      await load(pageNumber, true);
    } catch (exception) { setError(errorMessage(exception, 'Unable to remove this product.')); }
    finally { setBusyId(null); }
  }

  async function compare(product: SavedProduct) {
    setComparingId(product.id);
    try { setComparison(await savedProductsApi.compare(product.id)); setError(null); }
    catch (exception) { setError(errorMessage(exception, 'Unable to compare prices right now.')); }
    finally { setComparingId(null); }
  }

  function updateFilter(key: keyof SavedProductFilters, value: string) {
    requestSequence.current++;
    setPage(null);
    setPageNumber(0);
    setFilters((current) => ({ ...current, [key]: value || undefined }) as SavedProductFilters);
  }

  return <AppLayout>
    <section className="mb-7 flex flex-col gap-2 sm:flex-row sm:items-end sm:justify-between"><div><p className="text-sm font-semibold uppercase tracking-widest text-sky-700">Centralized wishlist</p><h1 className="mt-1 text-3xl font-bold tracking-tight text-slate-950">Saved products</h1><p className="mt-2 text-slate-600">Keep finds from Amazon India, Flipkart, Myntra, Meesho, AJIO, Nykaa Fashion, Nykaa, and Croma in one place.</p></div>{page && <p className="text-sm text-slate-500">{page.totalElements} saved {page.totalElements === 1 ? 'product' : 'products'}</p>}</section>
    <SaveProductForm onSave={save} disabled={loading} />
    <section aria-label="Search and filter saved products" className="mt-5 grid gap-3 rounded-2xl border border-slate-200 bg-white p-4 sm:grid-cols-2 lg:grid-cols-4">
      <label className="text-sm font-semibold text-slate-700">Search name<input value={filters.search ?? ''} onChange={(e) => updateFilter('search', e.target.value)} className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-normal" placeholder="Search saved products" /></label>
      <label className="text-sm font-semibold text-slate-700">Retailer<select value={filters.retailer ?? ''} onChange={(e) => updateFilter('retailer', e.target.value)} className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-normal"><option value="">All retailers</option>{['AMAZON','FLIPKART','MYNTRA','MEESHO','AJIO','NYKAA_FASHION','NYKAA','CROMA'].map((r) => <option key={r} value={r}>{r.replace('_', ' ')}</option>)}</select></label>
      <label className="text-sm font-semibold text-slate-700">Category<select value={filters.category ?? ''} onChange={(e) => updateFilter('category', e.target.value)} className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-normal"><option value="">All categories</option>{['ELECTRONICS','FASHION','FOOTWEAR','ACCESSORIES','BEAUTY_PERSONAL_CARE','LIFESTYLE_HOME_LIVING','OTHER'].map((c) => <option key={c} value={c}>{c.replaceAll('_', ' ')}</option>)}</select></label>
      <label className="text-sm font-semibold text-slate-700">Availability<select value={filters.availability ?? ''} onChange={(e) => updateFilter('availability', e.target.value)} className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-normal"><option value="">Any availability</option><option value="IN_STOCK">In stock</option><option value="OUT_OF_STOCK">Out of stock</option><option value="UNKNOWN">Unknown</option></select></label>
      <label className="text-sm font-semibold text-slate-700">Minimum price<input type="number" min="0" value={filters.minPrice ?? ''} onChange={(e) => updateFilter('minPrice', e.target.value)} className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-normal" /></label>
      <label className="text-sm font-semibold text-slate-700">Maximum price<input type="number" min="0" value={filters.maxPrice ?? ''} onChange={(e) => updateFilter('maxPrice', e.target.value)} className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-normal" /></label>
      <label className="text-sm font-semibold text-slate-700">Order<select value={filters.sort ?? 'RECENT'} onChange={(e) => updateFilter('sort', e.target.value)} className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-normal"><option value="RECENT">Recently saved</option><option value="OLDEST">Oldest saved</option></select></label>
      <button type="button" onClick={() => { requestSequence.current++; setPage(null); setPageNumber(0); setFilters({ sort: 'RECENT' }); }} className="self-end rounded-lg border border-slate-300 px-3 py-2 text-sm font-semibold text-slate-700 hover:bg-slate-50">Clear filters</button>
    </section>
    {notice && <p role="status" className="mt-4 rounded-xl bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</p>}
    {error && <p role="alert" className="mt-4 rounded-xl bg-rose-50 px-4 py-3 text-sm text-rose-800">{error}</p>}
    {loading && !page ? <div className="grid min-h-64 place-items-center"><LoaderCircle className="animate-spin text-sky-600" aria-label="Loading saved products" /></div> : page?.content.length === 0 ? <EmptyState /> : <>
      <div className="mt-7 grid auto-rows-fr gap-5 sm:grid-cols-2 xl:grid-cols-3">{page?.content.map((product) => <ProductCard key={product.id} product={product} busy={busyId === product.id} comparing={comparingId === product.id} onRefresh={refresh} onDelete={remove} onCompare={compare} />)}</div>
      {page && page.totalPages > 1 && <nav aria-label="Saved product pages" className="mt-8 flex items-center justify-center gap-3"><button disabled={page.first} onClick={() => setPageNumber(page.page - 1)} className="rounded-lg border px-3 py-2 text-sm font-semibold disabled:cursor-not-allowed disabled:text-slate-300">Previous</button><span className="text-sm text-slate-600">Page {page.page + 1} of {page.totalPages}</span><button disabled={page.last} onClick={() => setPageNumber(page.page + 1)} className="rounded-lg border px-3 py-2 text-sm font-semibold disabled:cursor-not-allowed disabled:text-slate-300">Next</button></nav>}
    </>}
    {comparison && <PriceComparisonDialog comparison={comparison} onClose={() => setComparison(null)} />}
  </AppLayout>;
}

function EmptyState() {
  return <div className="mt-7 grid min-h-64 place-items-center rounded-2xl border border-dashed border-slate-300 bg-white p-8 text-center"><div><PackageOpen className="mx-auto text-slate-400" size={38} /><h2 className="mt-3 font-bold text-slate-800">Your wishlist is ready</h2><p className="mt-1 text-sm text-slate-500">Paste a supported retailer product URL above to save your first item.</p></div></div>;
}
