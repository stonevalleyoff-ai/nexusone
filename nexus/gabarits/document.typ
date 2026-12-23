// Document : un bandeau de titre, puis des sections, des paragraphes, des listes, des tableaux.
#import "commun.typ": *
#let d = json("donnees.json")
#let p = palette(d.style)
#set document(title: d.titre)
#set page(paper: "a4", margin: (x: 2.3cm, top: 2.2cm, bottom: 2.3cm),
  footer: context align(center, text(size: 8.5pt, fill: p.doux.darken(20%))[#d.titre · page #counter(page).display() / #counter(page).final().first()]))
#set text(font: polices, size: 10.5pt, lang: "fr", fill: encre)
#set par(justify: true, leading: 0.72em, spacing: 1.1em)

#block(width: 100%, fill: p.accent, inset: (x: 16pt, y: 16pt), radius: 4pt)[
  #set par(justify: false)
  #text(size: 20pt, weight: "bold", fill: white, hyphenate: false, d.titre)
  #if d.sous_titre != "" [
    #v(-0.3em)
    #text(size: 11pt, fill: white.transparentize(10%), d.sous_titre)
  ]
]
#v(0.5cm)
#blocs(d.blocs, p)
