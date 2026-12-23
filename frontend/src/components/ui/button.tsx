import * as React from "react";
import { cva, type VariantProps } from "class-variance-authority";
import { cn } from "@/lib/utils";

const buttonVariants = cva(
  "inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-xl text-sm font-semibold transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#f04438]/40 focus-visible:ring-offset-2 disabled:pointer-events-none disabled:opacity-50 active:scale-[0.98] cursor-pointer",
  {
    variants: {
      variant: {
        primary: "bg-[#f04438] text-white shadow-sm shadow-[#f04438]/25 hover:bg-[#d92d20]",
        dark: "bg-[#171717] text-white shadow-sm hover:bg-[#262626]",
        secondary: "bg-neutral-100 text-[#171717] hover:bg-neutral-200",
        outline: "border border-neutral-200 bg-white text-[#171717] hover:bg-neutral-50",
        ghost: "text-neutral-700 hover:bg-neutral-100 hover:text-[#171717]",
        fresh: "bg-[#16a34a] text-white shadow-sm hover:bg-[#15803d]",
        danger: "bg-red-50 text-red-700 border border-red-200 hover:bg-red-100",
      },
      size: {
        sm: "h-9 px-3.5 text-xs",
        md: "h-11 px-5 text-sm",
        lg: "h-12 px-6 text-base",
        icon: "h-10 w-10 p-0",
      },
    },
    defaultVariants: {
      variant: "primary",
      size: "md",
    },
  }
);

export interface ButtonProps
  extends React.ButtonHTMLAttributes<HTMLButtonElement>,
    VariantProps<typeof buttonVariants> {}

export const Button = React.forwardRef<HTMLButtonElement, ButtonProps>(
  ({ className, variant, size, ...props }, ref) => (
    <button ref={ref} className={cn(buttonVariants({ variant, size }), className)} {...props} />
  )
);
Button.displayName = "Button";
