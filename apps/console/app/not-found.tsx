import Link from "next/link";

export default function NotFound() {
  return (
    <section className="hero">
      <p className="eyebrow">404 · NOT FOUND</p>
      <h1>这个对象不在当前租户里。</h1>
      <p className="lede">或被移动了，或从未被创建。LoomAI 不会用 403 告诉你它存在。</p>
      <p style={{ marginTop: 24 }}><Link className="btn secondary" href="/">返回工作台</Link></p>
    </section>
  );
}
