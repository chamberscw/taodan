"use client";

export default function ErrorPage({ reset }: { reset: () => void }) {
  return (
    <section className="hero">
      <p className="eyebrow">CONTROL PLANE · ERROR</p>
      <h1>这个页面没能赶上一次成功的读取。</h1>
      <p className="lede">
        先确认 MySQL 和 control API 在运行；然后重试。错误细节会带着 X-Request-Id 出现在 API 日志里。
      </p>
      <p style={{ marginTop: 24 }}>
        <button className="btn primary" type="button" onClick={reset}>重试</button>
      </p>
    </section>
  );
}
