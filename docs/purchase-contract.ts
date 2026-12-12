/** Wire contracts. Decimal values are JSON numbers; use lossless parsing for stored precision.
 * Treat monetary calculations in the browser as previews; BigDecimal server totals are authoritative. */
export type Decimal = number;
export type ISODate = string;
export type Instant = string;
export type UUID = string;
export type PurchaseStatus = 'DRAFT' | 'CONFIRMED' | 'CANCELLED' | 'PARTIALLY_RETURNED' | 'RETURNED';
export type PaymentStatus = 'UNPAID' | 'PARTIAL' | 'PAID';
export type PaymentMethod = 'CASH' | 'MOBILE_PAY' | 'BANK_TRANSFER';
export interface SupplierInput {
  supplierCode: string; name: string; status: 'ACTIVE' | 'INACTIVE';
  contactName?: string | null; phone?: string | null; email?: string | null;
  address?: string | null; note?: string | null;
}
export interface Supplier extends SupplierInput { id: number; shopId: number; createdAt: Instant; updatedAt: Instant }
type ItemBase = { productId: number; quantity: Decimal; purchaseUnit: string };
export type PurchaseItemInput = ItemBase & (
  { calculationMode: 'UNIT_COST'; unitCost: Decimal; totalPrice?: never } |
  { calculationMode: 'TOTAL_PRICE'; totalPrice: Decimal; unitCost?: never }
);
export interface PurchaseInput {
  requestId: UUID; supplierId?: number | null; supplierNameSnapshot?: string | null;
  purchaseDate?: ISODate; invoiceNo?: string | null; discountAmount?: Decimal;
  transportCost?: Decimal; otherCost?: Decimal; note?: string | null;
  items: PurchaseItemInput[]; expectedGrandTotal: Decimal; version?: number;
}
export interface InitialPayment { paymentMethod: PaymentMethod; amount: Decimal; paymentReference?: string | null; note?: string | null }
export interface ConfirmInput { requestId: UUID; version: number; expectedGrandTotal: Decimal; initialPayment?: InitialPayment }
export interface PaymentInput extends InitialPayment { requestId: UUID; paymentDate?: ISODate }
export interface CancelInput { requestId: UUID; version: number; reason: string }
export interface OpeningCostInput { requestId: UUID; expectedStock: Decimal; averageCost: Decimal; reason: string }
export interface ConversionInput { requestId: UUID; purchaseUnit: string; factor: Decimal }
export interface PurchaseHeader {
  id: number; shopId: number; supplierId: number | null; supplierNameSnapshot: string | null;
  purchaseNo: string; invoiceNo: string | null; purchaseDate: ISODate; currency: 'MMK' | 'JPY';
  subtotal: Decimal; discountAmount: Decimal; transportCost: Decimal; otherCost: Decimal;
  grandTotal: Decimal; paidAmount: Decimal; outstandingAmount: Decimal;
  status: PurchaseStatus; paymentStatus: PaymentStatus; note: string | null; requestId: UUID;
  createdBy: number; createdAt: Instant; updatedAt: Instant; confirmedBy: number | null;
  confirmedAt: Instant | null; cancelledBy: number | null; cancelledAt: Instant | null;
  cancellationReason: string | null; version: number;
}
export interface PurchaseItem {
  id: number; shopId: number; purchaseId: number; productId: number; lineNumber: number;
  productNameSnapshot: string; skuSnapshot: string | null; barcodeSnapshot: string | null;
  stockUnit: string; purchaseUnit: string; purchaseQuantity: Decimal; stockQuantity: Decimal;
  conversionFactor: Decimal; calculationMode: 'UNIT_COST' | 'TOTAL_PRICE'; unitCost: Decimal;
  lineSubtotal: Decimal; allocatedDiscount: Decimal; allocatedTransportCost: Decimal;
  allocatedOtherCost: Decimal; landedCost: Decimal; landedUnitCost: Decimal; createdAt: Instant;
}
export interface PurchasePayment {
  id: number; shopId: number; purchaseId: number; amount: Decimal; paymentMethod: PaymentMethod;
  paymentReference: string | null; paymentDate: ISODate; note: string | null;
  requestId: UUID; createdBy: number; createdAt: Instant; operation: 'CONFIRM' | 'PAYMENT';
}
export interface PurchaseDetails extends PurchaseHeader { items: PurchaseItem[]; payments: PurchasePayment[] }
export interface Page<T> { content: T[]; totalElements: number; totalPages: number; number: number; size: number; first: boolean; last: boolean; empty: boolean }
export interface ApiError { timestamp?: Instant; status: number; code: string; error?: string; message: string; path?: string }
export interface OutstandingSupplier {
  supplierId: number | null; localSupplierName: string | null; currency: string;
  purchaseValue: Decimal; paidAmount: Decimal; outstandingAmount: Decimal;
}
export interface PeriodTotal { period: ISODate; currency: string; purchaseCount: number; purchaseTotal: Decimal }
export interface PurchaseSummary {
  timezone: string; fromDate: ISODate; toDate: ISODate;
  totals: { currency: string; todayPurchaseTotal: Decimal; todayPurchaseCount: number; monthPurchaseTotal: Decimal;
    monthPurchaseCount: number; periodPurchaseTotal: Decimal; outstandingAmount: Decimal }[];
  cashPaid: { currency: string; paidAmount: Decimal }[]; activeSupplierCount: number;
  lastSevenDays: { date: ISODate; currency: string; purchaseTotal: Decimal; purchaseCount: number }[];
  recentPurchases: PurchaseHeader[];
  topProducts: { productId: number; stockUnit: string; currency: string; stockQuantity: Decimal; landedCost: Decimal }[];
  outstandingSuppliers: OutstandingSupplier[];
  returnsEnabled: false; returnedPurchaseValue: 0; supplierRefunds: 0;
}
