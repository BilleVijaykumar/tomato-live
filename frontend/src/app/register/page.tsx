"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { zodResolver } from "@hookform/resolvers/zod";
import { toast } from "sonner";
import { Bike, Flame, Loader2, Store, User } from "lucide-react";
import { ApiError } from "@/lib/api";
import { cn } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { homeRouteForRole } from "@/components/auth/role-guard";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";

const schema = z.object({
  name: z.string().min(2, "Name must be at least 2 characters").max(120),
  email: z.string().email("Enter a valid email"),
  password: z.string().min(8, "Password must be at least 8 characters"),
  role: z.enum(["CUSTOMER", "RESTAURANT", "RIDER"]),
  restaurantName: z.string().max(160).optional(),
  capacity: z.coerce.number().min(1).max(10).optional(),
});

type FormValues = z.infer<typeof schema>;

const ROLES = [
  { value: "CUSTOMER" as const, label: "Customer", desc: "Order & track live", icon: User },
  { value: "RESTAURANT" as const, label: "Restaurant", desc: "Manage kitchen", icon: Store },
  { value: "RIDER" as const, label: "Rider", desc: "Deliver orders", icon: Bike },
];

export default function RegisterPage() {
  const router = useRouter();
  const { user, loading, register: registerAccount } = useAuth();
  const [submitting, setSubmitting] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  useEffect(() => {
    if (!loading && user && !submitting) {
      router.replace(homeRouteForRole(user.role));
    }
  }, [loading, user, submitting, router]);

  const {
    register,
    handleSubmit,
    watch,
    setValue,
    formState: { errors },
  } = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { role: "CUSTOMER", capacity: 2 },
  });

  const selectedRole = watch("role");

  async function onSubmit(values: FormValues) {
    setSubmitting(true);
    setFormError(null);
    try {
      const createdUser = await registerAccount({
        name: values.name.trim(),
        email: values.email.trim(),
        password: values.password,
        role: values.role,
        restaurantName: values.role === "RESTAURANT" ? values.restaurantName?.trim() : undefined,
        capacity: values.role === "RIDER" ? values.capacity : undefined,
      });
      toast.success("Account created successfully!");
      router.replace(homeRouteForRole(createdUser.role));
    } catch (err) {
      const message =
        err instanceof ApiError
          ? err.message
          : "Unable to create your account right now. Please try again.";
      setFormError(message);
      toast.error(message);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="mx-auto max-w-lg px-4 py-14">
      <Card className="p-8">
        <div className="text-center">
          <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-[#f04438] text-white shadow-md shadow-[#f04438]/25">
            <Flame className="h-6 w-6 fill-white" />
          </span>
          <h1 className="mt-4 font-display text-2xl font-extrabold text-[#171717]">
            Create your account
          </h1>
          <p className="mt-1 text-sm text-neutral-500">
            Choose how you&apos;d like to use Tomato Live.
          </p>
        </div>

        <form onSubmit={handleSubmit(onSubmit)} className="mt-6 space-y-4">
          {formError && (
            <div
              role="alert"
              className="rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5 text-xs font-medium text-red-700"
            >
              {formError}
            </div>
          )}
          {/* Role Picker */}
          <div className="grid grid-cols-3 gap-2">
            {ROLES.map((r) => {
              const active = selectedRole === r.value;
              return (
                <button
                  key={r.value}
                  type="button"
                  onClick={() => setValue("role", r.value)}
                  className={cn(
                    "flex flex-col items-center rounded-2xl border p-3 text-center transition cursor-pointer",
                    active
                      ? "border-[#f04438] bg-[#fef3f2] text-[#d92d20]"
                      : "border-neutral-200 bg-white text-neutral-600 hover:bg-neutral-50"
                  )}
                >
                  <r.icon className="h-5 w-5" />
                  <span className="mt-1.5 text-xs font-bold">{r.label}</span>
                  <span className="text-[10px] text-neutral-500">{r.desc}</span>
                </button>
              );
            })}
          </div>

          <div>
            <label className="mb-1.5 block text-xs font-semibold text-neutral-700">Full Name</label>
            <Input placeholder="Aarav Sharma" {...register("name")} />
            {errors.name && <p className="mt-1 text-xs text-red-600">{errors.name.message}</p>}
          </div>

          <div>
            <label className="mb-1.5 block text-xs font-semibold text-neutral-700">Email</label>
            <Input type="email" placeholder="you@example.com" {...register("email")} />
            {errors.email && <p className="mt-1 text-xs text-red-600">{errors.email.message}</p>}
          </div>

          <div>
            <label className="mb-1.5 block text-xs font-semibold text-neutral-700">
              Password (min 8 chars)
            </label>
            <Input type="password" placeholder="StrongPassword123!" {...register("password")} />
            {errors.password && (
              <p className="mt-1 text-xs text-red-600">{errors.password.message}</p>
            )}
          </div>

          {selectedRole === "RESTAURANT" && (
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-neutral-700">
                Restaurant Name
              </label>
              <Input placeholder="Spice Garden Kitchen" {...register("restaurantName")} />
            </div>
          )}

          {selectedRole === "RIDER" && (
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-neutral-700">
                Order Carrying Capacity (1–10)
              </label>
              <Input type="number" min={1} max={10} {...register("capacity")} />
            </div>
          )}

          <Button type="submit" disabled={submitting} size="lg" className="w-full">
            {submitting && <Loader2 className="h-4 w-4 animate-spin" />}
            Create {selectedRole.charAt(0) + selectedRole.slice(1).toLowerCase()} Account
          </Button>
        </form>

        <p className="mt-6 text-center text-sm text-neutral-500">
          Already have an account?{" "}
          <Link href="/login" className="font-semibold text-[#f04438] hover:underline">
            Sign in
          </Link>
        </p>
      </Card>
    </div>
  );
}
