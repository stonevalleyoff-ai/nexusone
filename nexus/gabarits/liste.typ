// Liste à cocher : un titre, des cases dessinées, de la place pour écrire.
#import "commun.typ": *
#let d = json("donnees.json")
#let p = palette(d.style)
#set document(title: d.titre)
#set page(paper: "a4", margin: (x: 2.4cm, top: 2.2cm, bottom: 2.2cm))
#set text(font: polices, size: 12pt, lang: "fr", fill: encre)
#set par(leading: 0.7em, spacing: 0.9em)

#grid(columns: (auto, 1fr), gutter: 12pt, align: horizon,
  circle(radius: 16pt, fill: p.accent, align(center + horizon, text(fill: white, weight: "bold", size: 15pt, "✓"))),
  [
    #text(size: 22pt, weight: "bold", fill: p.accent, d.titre)
    #if d.sous_titre != "" [ \ #text(size: 10.5pt, fill: p.doux.darken(25%), d.sous_titre) ]
  ],
)
#v(-0.2cm)
#line(length: 100%, stroke: 1.2pt + p.accent)
#v(0.3cm)
#blocs(d.blocs, p, cocher: true)
