// Affiche : un grand titre, des formes, peu de mots, lisible de loin.
#import "commun.typ": *
#let d = json("donnees.json")
#let p = palette(d.style)
#set document(title: d.titre)
#set page(paper: "a4", margin: (x: 2cm, top: 2cm, bottom: 2cm),
  background: {
    place(top + left, rect(width: 100%, height: 9.2cm, fill: p.accent))
    place(top + right, dx: 3cm, dy: -3cm, circle(radius: 5cm, fill: p.accent.lighten(18%)))
    place(top + right, dx: -1.2cm, dy: 5.4cm, circle(radius: 2.1cm, fill: p.clair))
    place(bottom + left, dx: -2.5cm, dy: 2.5cm, circle(radius: 4.5cm, fill: p.clair))
    place(bottom + left, rect(width: 100%, height: 6mm, fill: p.accent))
  })
#set text(font: polices, size: 17pt, lang: "fr", fill: encre)
#set par(leading: 0.6em, spacing: 0.9em)

#block(height: 7.2cm, width: 100%, align(horizon)[
  #text(size: 44pt, weight: "bold", fill: white, d.titre)
  #if d.sous_titre != "" [
    #v(-0.2em)
    #text(size: 19pt, fill: white, d.sous_titre)
  ]
])
#v(1.2cm)
#for b in d.blocs {
  let genre = b.at("genre")
  if genre == "titre" {
    block(above: 0.9em, below: 0.5em, text(size: 24pt, weight: "bold", fill: p.accent, b.at("texte")))
  } else if genre == "texte" {
    par(text(size: 18pt, b.at("texte")))
  } else if genre == "points" {
    for point in b.at("points") {
      block(above: 0.5em, below: 0.5em, grid(columns: (22pt, 1fr), gutter: 6pt,
        circle(radius: 6pt, fill: p.accent), text(size: 18pt, point)))
    }
  } else if genre == "tableau" {
    set text(size: 12pt)
    tableau(b.at("lignes"), p)
  }
}
#if d.pied != "" {
  place(bottom + center, dy: -0.6cm, block(fill: white, inset: (x: 12pt, y: 6pt), radius: 4pt,
    text(size: 12pt, fill: p.accent.darken(15%), weight: "bold", d.pied)))
}
