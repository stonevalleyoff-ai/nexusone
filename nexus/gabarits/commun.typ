// Briques partagées par les gabarits de NEXUS (nexus/gabarits.py).
// Le contenu arrive par donnees.json : ce sont des chaînes, jamais du code Typst.

#let palettes = (
  sobre: (accent: rgb("#2b2b2b"), clair: rgb("#efefef"), doux: rgb("#8f8f8f")),
  bleu: (accent: rgb("#1f6f9c"), clair: rgb("#e3f0f7"), doux: rgb("#7fb2cf")),
  vert: (accent: rgb("#2f7d5b"), clair: rgb("#e4f3ec"), doux: rgb("#8cc4aa")),
  rouge: (accent: rgb("#a8432f"), clair: rgb("#f8e9e4"), doux: rgb("#d99a8a")),
  violet: (accent: rgb("#6a4c93"), clair: rgb("#eee8f6"), doux: rgb("#b3a0cf")),
  orange: (accent: rgb("#b85f0e"), clair: rgb("#fbeedd"), doux: rgb("#e0aa6e")),
)
#let palette(nom) = palettes.at(nom, default: palettes.bleu)
#let polices = ("DejaVu Sans", "Libertinus Serif")
#let encre = rgb("#1d1d1d")

// Une case à cocher dessinée (les listes s'impriment et se cochent au stylo).
#let case(p) = box(baseline: 1.5pt, rect(width: 10pt, height: 10pt, radius: 2pt, stroke: 0.9pt + p.accent))

#let tableau(lignes, p) = {
  let colonnes = calc.max(..lignes.map(l => l.len()))
  let cases = ()
  for (y, ligne) in lignes.enumerate() {
    for x in range(colonnes) {
      let mot = if x < ligne.len() { ligne.at(x) } else { "" }
      cases.push(if y == 0 { text(fill: white, weight: "bold", mot) } else if x == 0 { text(weight: "bold", mot) } else { mot })
    }
  }
  table(
    columns: (auto,) + (1fr,) * (colonnes - 1),
    inset: (x: 7pt, y: 8pt),
    align: (x, y) => if y == 0 { center + horizon } else { left + horizon },
    stroke: 0.5pt + p.doux,
    fill: (x, y) => if y == 0 { p.accent } else if calc.even(y) { p.clair } else { white },
    ..cases,
  )
}

// Les blocs d'un texte : titres, paragraphes, listes à puces ou à cocher, tableaux.
#let blocs(liste, p, cocher: false) = {
  for b in liste {
    let genre = b.at("genre")
    if genre == "titre" {
      block(above: 1.5em, below: 0.7em, sticky: true)[
        #text(size: 13pt, weight: "bold", fill: p.accent, b.at("texte"))
        #v(-0.55em)
        #line(length: 100%, stroke: 0.6pt + p.doux)
      ]
    } else if genre == "texte" {
      par(b.at("texte"))
    } else if genre == "points" {
      for point in b.at("points") {
        block(above: 0.55em, below: 0.55em, grid(
          columns: (16pt, 1fr), gutter: 4pt,
          if cocher { case(p) } else { text(fill: p.accent, weight: "bold", "•") },
          point,
        ))
      }
    } else if genre == "tableau" {
      block(above: 1em, below: 1em, tableau(b.at("lignes"), p))
    }
  }
}
