import { apiClient } from './client';
import type { PageResponse, PriceComparison, SavedProduct } from './types';

export interface SavedProductFilters {
  search?: string; retailer?: string; category?: string; minPrice?: string; maxPrice?: string;
  availability?: string; sort?: 'RECENT' | 'OLDEST';
}

export const savedProductsApi = {
  list: async (page = 0, filters: SavedProductFilters = {}) => {
    const params = Object.fromEntries(Object.entries(filters).filter(([, value]) => value !== undefined && value !== ''));
    return (await apiClient.get<PageResponse<SavedProduct>>('/saved-products', { params: { page, size: 20, ...params } })).data;
  },
  compare: async (id: string) => (await apiClient.get<PriceComparison>(`/saved-products/${id}/price-comparison`)).data,
  save: async (url: string) => (await apiClient.post<SavedProduct>('/saved-products', { url })).data,
  refresh: (id: string) => apiClient.post(`/saved-products/${id}/refresh`),
  remove: (id: string) => apiClient.delete(`/saved-products/${id}`)
};
