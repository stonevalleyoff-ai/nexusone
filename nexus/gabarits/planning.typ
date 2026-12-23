// Planning : une page en paysage, un grand tableau coloré.
#import "commun.typ": *
#let d = json("donnees.json")
#let p = palette(d.style)
#set document(title: d.titre)
#set page(paper: "a4", flipped: true, margin: (x: 1.6cm, top: 1.5cm, bottom: 1.4cm))
#set text(font: polices, size: 10.5pt, lang: "fr", fill: encre)
#set par(leading: 0.65em, spacing: 0.8em)

#grid(columns: (1fr, auto), align: horizon,
  [
    #text(size: 22pt, weight: "bold", fill: p.accent, d.titre)
    #if d.sous_titre != "" [ \ #text(size: 11pt, fill: p.doux.darken(25%), d.sous_titre) ]
  ],
  stack(dir: ltr, spacing: 5pt, ..range(3).map(i => circle(radius: 6pt, fill: p.accent.lighten(i * 30%)))),
)
#v(0.1cm)
#line(length: 100%, stroke: 1.2pt + p.accent)
#v(0.2cm)
#blocs(d.blocs, p)
