export type Role = "CUSTOMER" | "RESTAURANT" | "RIDER" | "ADMIN";

export type OrderStatus =
  | "PLACED"
  | "ACCEPTED"
  | "READY"
  | "PICKED_UP"
  | "DELIVERED"
  | "CANCELLED";

export type PaymentStatus = "PENDING" | "SUCCEEDED" | "FAILED";

export type OfferStatus = "PENDING" | "ACCEPTED" | "REJECTED" | "EXPIRED" | "CANCELLED";

export interface ApiErrorPayload {
  timestamp?: string;
  status?: number;
  error?: string;
  code?: string;
  message?: string;
  path?: string;
  details?: Record<string, string>;
}

export interface AuthSessionUser {
  userId: string;
  actorId: string;
  name?: string;
  email: string;
  role: Role;
}

export interface RestaurantResponse {
  id: string;
  ownerUserId: string;
  name: string;
  lat: number;
  lng: number;
  address?: string | null;
  avgPrepMinutes: number;
  open: boolean;
}

export interface RiderResponse {
  id: string;
  name: string;
  capacity: number;
  activeOrderCount: number;
  online: boolean;
  available: boolean;
  lat?: number | null;
  lng?: number | null;
  lastSeenAt?: string | null;
}

export interface OrderItemRequest {
  name: string;
  quantity: number;
  unit_price: number;
}

export interface OrderItemResponse {
  name: string;
  quantity: number;
  unitPrice: number;
}

export interface CreateOrderRequest {
  restaurant_id: string;
  items: OrderItemRequest[];
  total?: number;
  delivery_lat?: number;
  delivery_lng?: number;
  delivery_address?: string;
}

export interface OrderResponse {
  id: string;
  status: OrderStatus;
  total: number;
  payment_status: PaymentStatus;
  customer_id: string;
  restaurant_id: string;
  assigned_rider_id?: string | null;
  delivery_lat: number;
  delivery_lng: number;
  delivery_address?: string | null;
  items: OrderItemResponse[];
  estimated_eta_minutes?: number | null;
  cancellation_reason?: string | null;
  created_at?: string | null;
  accepted_at?: string | null;
  ready_at?: string | null;
  assigned_at?: string | null;
  picked_up_at?: string | null;
  delivered_at?: string | null;
  cancelled_at?: string | null;
}

export interface OrderHistoryResponse {
  fromStatus?: OrderStatus | null;
  toStatus: OrderStatus;
  changedByRole?: string | null;
  reason?: string | null;
  changedAt: string;
}

export interface TrackingEvent {
  event_type: "snapshot" | "status" | "rider_assigned" | "location";
  order_id: string;
  status: OrderStatus;
  rider_id?: string | null;
  lat?: number | null;
  lng?: number | null;
  distance_km?: number | null;
  eta_minutes?: number | null;
  message?: string | null;
  timestamp: string;
}

export interface OfferItem {
  offer_id: string;
  order_id: string;
  status: OfferStatus;
  distance_km: number;
  batched: boolean;
  expires_at: string;
  restaurant_name?: string | null;
  pickup_address?: string | null;
  pickup_lat?: number | null;
  pickup_lng?: number | null;
  delivery_address?: string | null;
  delivery_lat?: number | null;
  delivery_lng?: number | null;
  delivery_distance_km?: number | null;
  estimated_eta_minutes?: number | null;
  order_total?: number | null;
}

export interface RiderOffersResponse {
  offers: OfferItem[];
}

export interface AcceptOfferResponse {
  offer_id: string;
  order_id: string;
  rider_id: string;
  status: OfferStatus;
  order_status: OrderStatus;
  rider_active_orders: number;
  rider_capacity: number;
  batched: boolean;
  assigned_at: string;
}

export interface LocationUpdateResponse {
  riderId: string;
  lat: number;
  lng: number;
  online: boolean;
  recordedAt: string;
}

export interface SupportAskResponse {
  answer: string;
  grounded: boolean;
  order_found: boolean;
  order_id?: string | null;
  status?: OrderStatus | null;
  payment_status?: PaymentStatus | null;
  eta_minutes?: number | null;
  delay_reason?: string | null;
  rider_id?: string | null;
  rider_online?: boolean | null;
  tools_used?: string[];
  source?: string;
  facts?: Record<string, unknown>;
}

export interface EvalActorsResponse {
  riders: Array<{ id: string; token: string; capacity: number }>;
  restaurants: Array<{ id: string; token: string }>;
  customers: Array<{ id: string; token: string }>;
}

/** UI presentation layer for menu items (backend does not yet expose /menu endpoint). */
export interface MenuItemView {
  id: string;
  name: string;
  description: string;
  price: number;
  category: string;
  image: string;
  isVeg: boolean;
  bestseller?: boolean;
  rating?: number;
}

export interface RestaurantCardView extends RestaurantResponse {
  cuisine: string;
  rating: number;
  deliveryTimeMinutes: number;
  deliveryFee: number;
  priceForTwo: number;
  image: string;
  banner: string;
  featured?: boolean;
  offerTag?: string;
  isShowcaseFallback?: boolean;
  menu: MenuItemView[];
}

export interface CartItem {
  id: string;
  name: string;
  price: number;
  quantity: number;
  image: string;
  isVeg: boolean;
}
