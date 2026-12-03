import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { PriceComparisonDialog } from './PriceComparisonDialog';

afterEach(cleanup);

test('shows exact-match uncertainty and exhausted comparison budget distinctly', () => {
  render(<PriceComparisonDialog comparison={{
    savedProductId: 'saved-id', productName: 'Phone 256GB Blue', category: 'ELECTRONICS',
    variantLabel: '256GB / Blue', currency: 'INR', lowestPriceRetailer: null, lowestPrice: null,
    results: [
      { retailer: 'AMAZON', productName: null, imageUrl: null, currentPrice: null, currency: null,
        availability: 'UNKNOWN', productUrl: null, variantLabel: null,
        status: 'UNABLE_TO_VERIFY_EXACT_MATCH', priceFetchedAt: null },
      { retailer: 'FLIPKART', productName: null, imageUrl: null, currentPrice: null, currency: null,
        availability: 'UNKNOWN', productUrl: null, variantLabel: null,
        status: 'CREDIT_BUDGET_EXHAUSTED', priceFetchedAt: null }
    ]
  }} onClose={() => undefined} />);

  expect(screen.getByText('Unable to verify an exact product and variant match')).toBeTruthy();
  expect(screen.getByText('Comparison credit budget reached')).toBeTruthy();
  expect(screen.getByText('Variant: 256GB / Blue')).toBeTruthy();
});
