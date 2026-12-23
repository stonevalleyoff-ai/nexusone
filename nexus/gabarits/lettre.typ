// Lettre : expéditeur à gauche, destinataire à droite, objet, corps, signature.
#import "commun.typ": *
#let d = json("donnees.json")
#let p = palette(d.style)
#let m = d.meta
#set document(title: d.titre)
#set page(paper: "a4", margin: (left: 2.5cm, right: 2.3cm, top: 2.6cm, bottom: 2.4cm),
  background: place(top + left, rect(width: 9mm, height: 100%, fill: p.accent)))
#set text(font: polices, size: 10.5pt, lang: "fr", fill: encre)
#set par(justify: true, leading: 0.72em, spacing: 1.15em)

#grid(columns: (1fr, 1fr), gutter: 1cm,
  [
    #for (i, ligne) in m.at("expediteur", default: ()).enumerate() {
      if i == 0 { text(weight: "bold", fill: p.accent, size: 11.5pt, ligne) } else { text(size: 9.5pt, ligne) }
      linebreak()
    }
  ],
  [
    #v(2.2cm)
    #for (i, ligne) in m.at("destinataire", default: ()).enumerate() {
      if i == 0 { text(weight: "bold", ligne) } else { ligne }
      linebreak()
    }
    #v(0.5cm)
    #text(fill: p.accent.darken(10%), m.at("lieu_date", default: ""))
  ],
)
#v(0.9cm)
#if m.at("objet", default: "") != "" [
  #block(fill: p.clair, inset: (x: 10pt, y: 8pt), radius: 3pt, width: 100%)[
    #text(weight: "bold", fill: p.accent, "Objet : ") #text(weight: "bold", m.objet)
  ]
  #v(0.5cm)
]
#blocs(d.blocs, p)
#v(1.1cm)
#align(right, block(width: 7cm, align(left)[
  #text(weight: "bold", m.at("signature", default: ""))
]))
