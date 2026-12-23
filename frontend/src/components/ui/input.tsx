import * as React from "react";
import { cn } from "@/lib/utils";

export const Input = React.forwardRef<HTMLInputElement, React.InputHTMLAttributes<HTMLInputElement>>(
  ({ className, type = "text", ...props }, ref) => (
    <input
      ref={ref}
      type={type}
      className={cn(
        "flex h-11 w-full rounded-xl border border-neutral-200 bg-white px-3.5 py-2 text-sm text-[#171717] placeholder:text-neutral-400 shadow-xs transition-colors focus:border-[#f04438] focus:outline-none focus:ring-2 focus:ring-[#f04438]/15 disabled:cursor-not-allowed disabled:opacity-50",
        className
      )}
      {...props}
    />
  )
);
Input.displayName = "Input";
