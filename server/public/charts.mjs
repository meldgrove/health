// Charts as SVG. Every chart shows single values under the pointer.
const NS = "http://www.w3.org/2000/svg"

/** An SVG or HTML element. children: elements or texts. */
export function el(name, attributes = {}, ...children) {
  const svg = ["svg", "path", "rect", "line", "circle", "text", "g"].includes(name)
  const node = svg ? document.createElementNS(NS, name) : document.createElement(name)
  for (const [key, value] of Object.entries(attributes)) {
    if (value === undefined || value === false) continue
    if (key.startsWith("on")) node.addEventListener(key.slice(2), value)
    else node.setAttribute(key, value === true ? "" : value)
  }
  node.append(...children.flat().filter((c) => c !== null && c !== undefined && c !== false))
  return node
}

/**
 * draw(plot) draws again whenever the width changes. onPoint gets the place
 * from 0 to 1 along the plot, or null. right: room for labels beside it.
 */
export function chart({ label, height, axis = 22, right = 0, draw, onPoint }) {
  const svg = el("svg", { role: "img", "aria-label": label, height: height + axis })
  let width = 0
  let cross = null
  const wide = () => width - right
  const render = () => {
    svg.replaceChildren()
    cross = el("line", { y1: 0, y2: height, stroke: "var(--soft)", visibility: "hidden" })
    const written = []
    const add = (name, attributes, ...children) => { const node = el(name, attributes, ...children); svg.append(node); return node }
    const text = (content, x, y, anchor = "middle") => {
      // Left out where it would cover an earlier text.
      const w = content.length * 6.6, from = Math.min(Math.max(anchor === "start" ? x : anchor === "end" ? x - w : x - w / 2, 0), width - w)
      if (written.some((o) => from < o.to + 6 && from + w > o.from - 6 && Math.abs(o.y - y) < 13)) return
      written.push({ from, to: from + w, y })
      add("text", { x: anchor === "start" ? from : anchor === "end" ? from + w : from + w / 2, y, "text-anchor": anchor }, content)
    }
    draw({
      wide: wide(), height, add, text,
      grid(y, name) {
        add("line", { x1: 0, x2: width, y1: y, y2: y, stroke: "var(--hair)" })
        if (name) text(name, width, y - 4, "end")
      },
      line(points, color) {
        if (points.length === 1) return add("circle", { cx: points[0][0], cy: points[0][1], r: 2.5, fill: color })
        add("path", { d: "M" + points.map(([x, y]) => `${x.toFixed(1)} ${y.toFixed(1)}`).join("L"), fill: "none", stroke: color, "stroke-width": 2, "stroke-linejoin": "round", "stroke-linecap": "round" })
      },
      bar: (x, y, w, h, color, radius = 3) => add("rect", { x, y, width: Math.max(w, 0), height: Math.max(h, 0), rx: Math.min(radius, w / 2, h / 2), fill: color }),
      axis(ticks) {
        const y = height + 16
        text(ticks[0][1], ticks[0][0], y, "start")
        text(ticks.at(-1)[1], ticks.at(-1)[0], y, "end")
        for (const [x, name] of ticks.slice(1, -1)) text(name, x, y)
      }
    })
    svg.append(cross)
  }
  new ResizeObserver(([entry]) => {
    const now = Math.floor(entry.contentRect.width)
    if (now && now !== width) { width = now; render() }
  }).observe(svg)
  if (onPoint) {
    svg.addEventListener("pointermove", (event) => {
      const at = Math.min(Math.max((event.clientX - svg.getBoundingClientRect().left) / wide(), 0), 1)
      for (const x of ["x1", "x2"]) cross.setAttribute(x, at * wide())
      cross.setAttribute("visibility", "visible")
      onPoint(at)
    })
    for (const end of ["pointerleave", "pointercancel"]) svg.addEventListener(end, () => { cross.setAttribute("visibility", "hidden"); onPoint(null) })
  }
  return svg
}

/** Maps values to the height of a plot, with air at both ends. */
export const scale = (low, high, height, air = 0) => (value) => air + (height - 2 * air) * (1 - (value - low) / (high - low))
