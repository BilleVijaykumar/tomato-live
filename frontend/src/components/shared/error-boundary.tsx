"use client";

import * as React from "react";
import { AlertTriangle, RotateCcw } from "lucide-react";
import { Button } from "@/components/ui/button";

interface State {
  hasError: boolean;
  message: string;
}

export class ErrorBoundary extends React.Component<{ children: React.ReactNode }, State> {
  state: State = { hasError: false, message: "" };

  static getDerivedStateFromError(error: Error): State {
    return { hasError: true, message: error.message };
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="mx-auto my-20 max-w-md rounded-3xl border border-red-200 bg-red-50/60 p-8 text-center">
          <AlertTriangle className="mx-auto h-10 w-10 text-[#f04438]" />
          <h2 className="mt-4 font-display text-lg font-bold text-[#171717]">
            Something went wrong
          </h2>
          <p className="mt-2 text-sm text-neutral-600">
            We hit an unexpected issue displaying this page. Please try reloading.
          </p>
          <Button
            className="mt-6"
            onClick={() => this.setState({ hasError: false, message: "" })}
          >
            <RotateCcw className="h-4 w-4" /> Reload view
          </Button>
        </div>
      );
    }
    return this.props.children;
  }
}
