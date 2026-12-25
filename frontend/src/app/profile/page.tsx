"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { Bike, LogOut, Mail, Store, User } from "lucide-react";
import { useAuth } from "@/components/providers/auth-provider";
import { RoleGuard, homeRouteForRole } from "@/components/auth/role-guard";
import { Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";

function ProfileContent() {
  const { user, logout } = useAuth();
  const router = useRouter();

  if (!user) return null;

  const roleLabel =
    user.role === "RESTAURANT"
      ? "Restaurant Partner"
      : user.role === "RIDER"
      ? "Delivery Partner"
      : "Customer";

  const RoleIcon =
    user.role === "RESTAURANT" ? Store : user.role === "RIDER" ? Bike : User;

  async function handleSignOut() {
    await logout();
    router.replace("/login");
  }

  return (
    <div className="mx-auto max-w-xl px-4 py-14 sm:px-6">
      <Card className="p-8">
        <div className="flex items-center gap-4">
          <span className="flex h-14 w-14 items-center justify-center rounded-2xl bg-[#fef3f2] text-[#f04438]">
            <RoleIcon className="h-7 w-7" />
          </span>
          <div className="min-w-0">
            <h1 className="truncate font-display text-2xl font-extrabold text-[#171717]">
              {user.name || user.email.split("@")[0]}
            </h1>
            <p className="text-sm font-semibold text-[#f04438]">{roleLabel}</p>
          </div>
        </div>

        <div className="mt-6 space-y-3 rounded-2xl bg-[#fafaf8] border border-neutral-100 p-4 text-sm">
          <div className="flex items-center gap-2.5 text-neutral-700">
            <Mail className="h-4 w-4 text-neutral-400" />
            <span className="truncate">{user.email}</span>
          </div>
        </div>

        <div className="mt-6 flex flex-wrap gap-3">
          <Link href={homeRouteForRole(user.role)} className="flex-1">
            <Button variant="dark" className="w-full">
              Go to {user.role === "CUSTOMER" ? "Home" : "Dashboard"}
            </Button>
          </Link>
          <Button variant="danger" onClick={handleSignOut}>
            <LogOut className="h-4 w-4" /> Sign out
          </Button>
        </div>
      </Card>
    </div>
  );
}

export default function ProfilePage() {
  return (
    <RoleGuard allowedRoles={["CUSTOMER", "RESTAURANT", "RIDER"]}>
      <ProfileContent />
    </RoleGuard>
  );
}
