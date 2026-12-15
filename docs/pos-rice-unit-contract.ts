/** Backend JSON contract. Decimal numbers must be handled with fixed-point arithmetic in UI calculations. */
export type Decimal = number;
export type SaleUnit = 'STOCK' | 'KYATTHA' | 'CUP';
export interface PyiSaleConversion {
  baseUnit: string; saleUnit: 'CUP'; displayUnitName: string;
  unitsPerBase: Decimal; stockQuantityPerSaleUnit: Decimal;
}
export interface PyiSaleConfiguration { enabled: boolean; unitsPerBase: Decimal }

export interface ReceiptItemRequest {
  productId: string;
  barcode?: string | null;
  sku?: string | null;
  productName?: string | null;
  qty: Decimal;
  price?: Decimal | null;
  discountPercent?: Decimal | null;
  taxable?: boolean | null;
  lineTotal?: Decimal | null;
  customLineTotal?: Decimal | null;
  saleUnit?: string | null;
  saleQuantity?: Decimal | null;
  priceOverride?: boolean | null;
}

export interface ReceiptCreateRequest {
  requestId: string;
  staffId?: string | null;
  staffName?: string | null;
  staffRole?: string | null;
  paymentMethod: string;
  subtotal?: Decimal | null;
  taxAmount?: Decimal | null;
  discountPercent?: Decimal | null;
  grandTotal?: Decimal | null;
  cashGiven?: Decimal | null;
  changeAmount?: Decimal | null;
  items: ReceiptItemRequest[];
}

export interface ReceiptResponse {
  id: number;
  receiptNo: string;
  status: string;
  grandTotal: Decimal;
  createdAt: string;
}

export interface ReceiptItemResponse {
  id: number | null;
  productId: string | null;
  barcode: string | null;
  sku: string | null;
  productName: string | null;
  qty: Decimal | null;
  price: Decimal | null;
  originalUnitPrice: Decimal | null;
  priceOverridden: boolean | null;
  priceOverrideUserId: number | null;
  priceOverrideStaffId: number | null;
  priceOverriddenAt: string | null;
  customLineTotal: Decimal | null;
  normalLineTotal: Decimal | null;
  effectiveUnitPrice: Decimal | null;
  priceDifference: Decimal | null;
  saleUnit: string | null;
  saleQuantity: Decimal | null;
  stockUnit: string | null;
  saleUnitLabel: string | null;
  conversionFactorSnapshot: Decimal | null;
  discountPercent: Decimal | null;
  taxable: boolean | null;
  lineTotal: Decimal | null;
  unitCostAtSale: Decimal | null;
  costOfGoodsSold: Decimal | null;
  grossProfit: Decimal | null;
}

export interface ReceiptListResponse {
  id: number | null;
  receiptNo: string | null;
  staffId: string | null;
  staffName: string | null;
  staffRole: string | null;
  paymentMethod: string | null;
  subtotal: Decimal | null;
  taxAmount: Decimal | null;
  discountPercent: Decimal | null;
  grandTotal: Decimal | null;
  cashGiven: Decimal | null;
  changeAmount: Decimal | null;
  shopId: number | null;
  shopCode: string | null;
  shopName: string | null;
  shopAddress: string | null;
  createdByUserId: number | null;
  createdByStaffId: number | null;
  createdByUsername: string | null;
  createdByName: string | null;
  createdByRole: string | null;
  voidedAt: string | null;
  voidedByUserId: number | null;
  voidedByStaffId: number | null;
  voidReason: string | null;
  status: string | null;
  createdAt: string | null;
  items: ReceiptItemResponse[] | null;
}

export interface ProductResponse {
  id: number | null;
  sku: string | null;
  product_name: string | null;
  product_price: Decimal | null;
  product_quantity_amount: Decimal | null;
  availableForSale: boolean | null;
  barcode: string | null;
  category: string | null;
  unit: string | null;
  product_type: 'DRINK' | 'FOOD' | 'SNACK' | 'OTHER' | null;
  product_discount: Decimal | null;
  note: string | null;
  image_path: string | null;
  totalStock: Decimal | null;
  soldQuantity: Decimal | null;
  remainingStock: Decimal | null;
  stockCorrection: Decimal | null;
  openingBalance: Decimal | null;
  historicalSoldQuantity: Decimal | null;
  stockTrackingStartedAt: string | null;
  stockTrackingBasis: string | null;
  productMasterId: number | null;
  saleConversion: PyiSaleConversion | null;
  supportedQuantityPrecision: number;
}

export interface PurchaseItemInput {
  productId: number; quantity: Decimal; purchaseUnit: string;
  calculationMode: 'UNIT_COST' | 'TOTAL_PRICE'; unitCost?: Decimal | null; totalPrice?: Decimal | null;
}
export interface PurchaseReturnItemInput { purchaseItemId: number; stockQuantity: Decimal }
export const endpoints = {
  checkout: '/api/pos/receipts',
  receipt: (receiptNo: string) => '/api/pos/receipts/' + encodeURIComponent(receiptNo),
  saleConversion: (id: number) => '/api/products/' + id + '/sale-conversion',
} as const;
// Request saleUnit values are case insensitive. Stored response saleUnit is lowercase.
export const riceExamples: Record<string, ReceiptItemRequest> = {
  wholePyi: { productId:'23', qty:1, saleUnit:'STOCK', saleQuantity:1 },
  halfPyi: { productId:'23', qty:0.5, saleUnit:'STOCK', saleQuantity:0.5 },
  oneCan: { productId:'23', qty:0.125, saleUnit:'CUP', saleQuantity:1 },
  oneAndHalfPyi: { productId:'23', qty:1.5, saleUnit:'STOCK', saleQuantity:1.5 },
  piece: { productId:'24', qty:1, saleUnit:'STOCK', saleQuantity:1 },
  kyattha: { productId:'25', qty:0.25, saleUnit:'KYATTHA', saleQuantity:25 },
};
export const oneCanCheckout: ReceiptCreateRequest = {
  requestId:'rice-can-001',paymentMethod:'CASH',subtotal:750,taxAmount:0,discountPercent:0,
  grandTotal:750,cashGiven:1000,changeAmount:250,
  items:[{...riceExamples.oneCan,price:6000,discountPercent:0,taxable:true,lineTotal:750}],
};
export const QUANTITY_SCALE = 1000n;
export const MONEY_SCALE = 100n;
/** Positive values only; HALF_UP at the existing monetary line boundary. */
export function proportionalLineMinor(priceMinor: bigint, quantityMilli: bigint): bigint {
  return (priceMinor * quantityMilli + QUANTITY_SCALE / 2n) / QUANTITY_SCALE;
}
/** Validate metadata from ProductResponse before calling; no implicit cup convention. */
export function cupStockMilli(wholeCans: bigint, stockQuantityPerSaleUnitMilli: bigint): bigint {
  if (wholeCans <= 0n || stockQuantityPerSaleUnitMilli !== 125n) throw new Error('Unsupported sale conversion');
  return wholeCans * stockQuantityPerSaleUnitMilli;
}
