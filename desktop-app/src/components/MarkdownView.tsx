import { Check, Copy } from "lucide-react";
import { useState, type ReactNode } from "react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";

interface MarkdownViewProps {
  content: string;
  compact?: boolean;
}

function CodeBlock({ className, children }: { className?: string; children: ReactNode }) {
  const [copied, setCopied] = useState(false);
  const raw = String(children).replace(/\n$/, "");
  const isInline = !className && !raw.includes("\n");

  if (isInline) {
    return (
      <code
        className="px-1.5 py-0.5 text-[0.88em] font-mono rounded-md border"
        style={{
          backgroundColor: "var(--glass-elevated)",
          color: "var(--accent-info)",
          borderColor: "var(--glass-border)",
        }}
      >
        {children}
      </code>
    );
  }

  const lang = (className ?? "").replace("language-", "").trim();

  const handleCopy = () => {
    void navigator.clipboard?.writeText(raw).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    });
  };

  return (
    <div className="my-2.5 overflow-hidden glass-code-block">
      <div
        className="flex items-center justify-between px-3 py-1.5 text-xs border-b"
        style={{
          backgroundColor: "var(--glass-elevated)",
          borderColor: "var(--glass-border)",
          color: "var(--text-muted)",
        }}
      >
        <div className="flex items-center gap-2">
          <span className="inline-flex gap-1 opacity-70">
            <span className="w-2 h-2 rounded-full" style={{ backgroundColor: "var(--status-danger)" }} />
            <span className="w-2 h-2 rounded-full" style={{ backgroundColor: "var(--status-warning)" }} />
            <span className="w-2 h-2 rounded-full" style={{ backgroundColor: "var(--status-success)" }} />
          </span>
          <span className="font-mono uppercase tracking-wider">{lang || "код"}</span>
        </div>
        <button
          type="button"
          onClick={handleCopy}
          className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md hover:opacity-90 cursor-pointer transition-colors"
          style={{
            backgroundColor: copied ? "var(--glass-interactive)" : "transparent",
            color: copied ? "var(--status-success)" : "var(--text-secondary)",
          }}
        >
          {copied ? <Check size={13} /> : <Copy size={13} />}
          <span>{copied ? "Скопировано" : "Копировать"}</span>
        </button>
      </div>
      <pre className="p-3 overflow-x-auto text-[13px] leading-relaxed font-mono m-0">
        <code>{raw}</code>
      </pre>
    </div>
  );
}

export function MarkdownView({ content, compact = false }: MarkdownViewProps) {
  return (
    <div
      className={`markdown-body ${compact ? "text-[13.5px] leading-relaxed" : "text-[14.5px] leading-relaxed"} space-y-2`}
      style={{ color: "var(--text-primary)" }}
    >
      <ReactMarkdown
        remarkPlugins={[remarkGfm]}
        components={{
          h1: ({ children }) => (
            <h1 className="editorial-heading text-lg font-bold mt-2 mb-1">{children}</h1>
          ),
          h2: ({ children }) => (
            <h2 className="editorial-heading text-base font-semibold mt-2 mb-1">{children}</h2>
          ),
          h3: ({ children }) => (
            <h3 className="editorial-heading text-sm font-semibold mt-1.5 mb-0.5">{children}</h3>
          ),
          p: ({ children }) => <p className="m-0 whitespace-pre-wrap">{children}</p>,
          ul: ({ children }) => <ul className="list-disc pl-5 space-y-1 my-1">{children}</ul>,
          ol: ({ children }) => <ol className="list-decimal pl-5 space-y-1 my-1">{children}</ol>,
          li: ({ children }) => <li>{children}</li>,
          a: ({ href, children }) => (
            <a
              href={href}
              target="_blank"
              rel="noreferrer"
              className="underline underline-offset-2"
              style={{ color: "var(--accent-primary)" }}
            >
              {children}
            </a>
          ),
          blockquote: ({ children }) => (
            <blockquote
              className="pl-3.5 py-1 pr-2 rounded-r-lg border-l-2 my-2 italic"
              style={{
                borderColor: "var(--accent-primary)",
                backgroundColor: "var(--glass-elevated)",
                color: "var(--text-secondary)",
              }}
            >
              {children}
            </blockquote>
          ),
          table: ({ children }) => (
            <div className="overflow-x-auto my-2 rounded-xl border" style={{ borderColor: "var(--glass-border)" }}>
              <table className="w-full text-left border-collapse text-xs">{children}</table>
            </div>
          ),
          th: ({ children }) => (
            <th
              className="px-2.5 py-1.5 border-b font-semibold"
              style={{
                borderColor: "var(--glass-border)",
                backgroundColor: "var(--glass-elevated)",
              }}
            >
              {children}
            </th>
          ),
          td: ({ children }) => (
            <td className="px-2.5 py-1.5 border-b" style={{ borderColor: "var(--glass-border)" }}>
              {children}
            </td>
          ),
          code: ({ className, children }) => <CodeBlock className={className}>{children}</CodeBlock>,
        }}
      >
        {content}
      </ReactMarkdown>
    </div>
  );
}
