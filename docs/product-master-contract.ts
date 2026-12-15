/** Actual wire contracts. IDs always identify their own resource, never interchangeable with product IDs. */
export type ISOInstant = string;
export type ProductType = 'DRINK' | 'FOOD' | 'SNACK' | 'OTHER';
export interface Sort { empty: boolean; sorted: boolean; unsorted: boolean }
export interface Page<T> {
  content: T[]; totalElements: number; totalPages: number; number: number; size: number;
  numberOfElements: number; first: boolean; last: boolean; empty: boolean; sort: Sort;
  pageable: { pageNumber: number; pageSize: number; offset: number; paged: boolean; unpaged: boolean; sort: Sort };
}
export interface ProductCategory {
  id: number; shopId: number; code: string; name: string; description: string | null; active: boolean;
  createdAt: ISOInstant; updatedAt: ISOInstant; createdByUserId: number | null;
}
export interface ProductMaster {
  id: number; shopId: number; productName: string; unit: string;
  categoryId: number; categoryCode: string; categoryName: string; productType: ProductType;
  imagePath: string | null; note: string | null; active: boolean; version: number;
  createdAt: ISOInstant; updatedAt: ISOInstant;
}
export interface ProductCategoryCreateRequest {
  code: string; name: string; description?: string | null; active?: boolean | null;
}
export interface ProductCategoryUpdateRequest {
  code?: string | null; name: string; description?: string | null; active?: boolean | null;
}
export interface CatalogAvailabilityRequest { active: boolean }
/** Convert these fields to FormData; do not send JSON or set multipart Content-Type manually. */
export interface ProductMasterCreateRequest {
  productName: string; categoryId: number; unit: string; productType?: ProductType | null;
  note?: string | null; image?: File | null;
}
export interface ProductMasterUpdateRequest extends ProductMasterCreateRequest {
  version: number; removeImage?: boolean;
}
export interface MasterBasedProductCreateInput {
  productMasterId: number; sku: string; product_price: string;
  product_quantity_amount?: string; barcode?: string; product_discount?: string; note?: string; image?: File;
}
export interface ProductResponse {
  id: number; sku: string; product_name: string; product_price: number; product_quantity_amount: number;
  availableForSale: boolean; barcode: string | null; category: string | null; unit: string | null;
  product_type: ProductType | null; product_discount: number; note: string | null; image_path: string | null;
  totalStock: number; soldQuantity: number; remainingStock: number; stockCorrection: number;
  openingBalance: number; historicalSoldQuantity: number; stockTrackingStartedAt: ISOInstant;
  stockTrackingBasis: string; productMasterId: number | null;
}
export type ProductCategoryPage = Page<ProductCategory>;
export type ProductMasterPage = Page<ProductMaster>;
export interface ApiError {
  timestamp?: ISOInstant; status: number; code: string; error?: string; message: string; path?: string;
  fieldErrors?: { field: string; message: string }[];
}
