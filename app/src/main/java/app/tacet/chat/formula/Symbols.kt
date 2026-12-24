package app.tacet.chat.formula

import app.tacet.chat.formula.Formula.Face
import app.tacet.chat.formula.Formula.Kind
import app.tacet.chat.formula.Formula.Operator
import app.tacet.chat.formula.Formula.Symbol

/** What the names after a backslash stand for. */
internal val SYMBOLS: Map<String, Symbol> = buildMap {
    fun add(kind: Kind, face: Face, names: String) =
        names.trim().split(Regex("\\s+")).chunked(2).forEach { (name, sign) -> put(name, Symbol(sign, kind, face)) }

    add(
        Kind.ORDINARY, Face.ITALIC,
        """alpha α beta β gamma γ delta δ epsilon ϵ varepsilon ε zeta ζ eta η theta θ vartheta ϑ iota ι kappa κ
        lambda λ mu μ nu ν xi ξ omicron ο pi π varpi ϖ rho ρ varrho ϱ sigma σ varsigma ς tau τ upsilon υ phi ϕ
        varphi φ chi χ psi ψ omega ω imath ı jmath ȷ""",
    )
    add(
        Kind.ORDINARY, Face.UPRIGHT,
        """Gamma Γ Delta Δ Theta Θ Lambda Λ Xi Ξ Pi Π Sigma Σ Upsilon Υ Phi Φ Psi Ψ Omega Ω infty ∞ partial ∂
        nabla ∇ hbar ℏ ell ℓ Re ℜ Im ℑ wp ℘ aleph ℵ emptyset ∅ varnothing ∅ forall ∀ exists ∃ nexists ∄ neg ¬ lnot ¬
        top ⊤ bot ⊥ angle ∠ measuredangle ∡ triangle △ square □ blacksquare ■ Box □ qed □ checkmark ✓ degree °
        prime ′ dots … ldots … cdots ⋯ vdots ⋮ ddots ⋱ dotsc … dotsb ⋯ dotsm ⋯ dotsi ⋯ dotso … flat ♭ sharp ♯
        natural ♮ clubsuit ♣ diamondsuit ♢ heartsuit ♡ spadesuit ♠ dagger † ddagger ‡ S § P ¶ pounds £ euro € AA Å
        lbrace { rbrace } vert | Vert ‖ backslash \""",
    )
    add(
        Kind.BINARY, Face.UPRIGHT,
        """pm ± mp ∓ times × div ÷ cdot · ast ∗ star ⋆ circ ∘ bullet • cup ∪ cap ∩ uplus ⊎ sqcup ⊔ sqcap ⊓ setminus ∖
        smallsetminus ∖ wedge ∧ land ∧ vee ∨ lor ∨ oplus ⊕ ominus ⊖ otimes ⊗ oslash ⊘ odot ⊙ wr ≀ amalg ⨿ diamond ⋄
        triangleleft ◁ triangleright ▷ ltimes ⋉ rtimes ⋊ boxplus ⊞ boxtimes ⊠""",
    )
    add(
        Kind.RELATION, Face.UPRIGHT,
        """le ≤ leq ≤ leqslant ⩽ ge ≥ geq ≥ geqslant ⩾ ne ≠ neq ≠ ll ≪ gg ≫ lll ⋘ ggg ⋙ equiv ≡ approx ≈ approxeq ≊ sim ∼
        simeq ≃ cong ≅ ncong ≇ propto ∝ varpropto ∝ doteq ≐ triangleq ≜ coloneqq ≔ asymp ≍ prec ≺ succ ≻ preceq ⪯ succeq ⪰
        in ∈ notin ∉ ni ∋ subset ⊂ supset ⊃ subseteq ⊆ supseteq ⊇ subsetneq ⊊ supsetneq ⊋ nsubseteq ⊈ sqsubseteq ⊑
        sqsupseteq ⊒ mid ∣ nmid ∤ parallel ∥ nparallel ∦ perp ⊥ vdash ⊢ dashv ⊣ models ⊨ vDash ⊨ Vdash ⊩ bowtie ⋈
        lesssim ≲ gtrsim ≳ nless ≮ ngtr ≯ nleq ≰ ngeq ≱ therefore ∴ because ∵
        to → rightarrow → gets ← leftarrow ← leftrightarrow ↔ Rightarrow ⇒ implies ⟹ Leftarrow ⇐ impliedby ⟸
        Leftrightarrow ⇔ iff ⟺ longrightarrow ⟶ longleftarrow ⟵ longleftrightarrow ⟷ Longrightarrow ⟹ Longleftarrow ⟸
        Longleftrightarrow ⟺ mapsto ↦ longmapsto ⟼ hookrightarrow ↪ hookleftarrow ↩ uparrow ↑ downarrow ↓ updownarrow ↕
        Uparrow ⇑ Downarrow ⇓ nearrow ↗ searrow ↘ swarrow ↙ nwarrow ↖ rightharpoonup ⇀ rightharpoondown ⇁
        leftharpoonup ↼ leftharpoondown ↽ rightleftharpoons ⇌ rightsquigarrow ⇝ leadsto ⇝ nrightarrow ↛ nRightarrow ⇏
        twoheadrightarrow ↠ circlearrowleft ↺ circlearrowright ↻""",
    )
    add(Kind.OPEN, Face.UPRIGHT, "langle ⟨ lfloor ⌊ lceil ⌈ lvert | lVert ‖ lbrack [ lparen ( ulcorner ⌜")
    add(Kind.CLOSE, Face.UPRIGHT, "rangle ⟩ rfloor ⌋ rceil ⌉ rvert | rVert ‖ rbrack ] rparen ) urcorner ⌝")
    add(Kind.COMMA, Face.UPRIGHT, "colon :")

    // The fonts of the phone may lack these. The replacements say the same.
    for ((name, plain) in listOf(
        "leqslant" to "≤", "geqslant" to "≥", "implies" to "⇒", "impliedby" to "⇐", "iff" to "⇔", "Longrightarrow" to "⇒",
        "Longleftarrow" to "⇐", "Longleftrightarrow" to "⇔", "longrightarrow" to "→", "longleftarrow" to "←",
        "longleftrightarrow" to "↔", "longmapsto" to "↦", "preceq" to "≼", "succeq" to "≽", "coloneqq" to ":=",
        "cdots" to "···", "nexists" to "∄", "leadsto" to "→", "rightsquigarrow" to "→", "ell" to "l", "jmath" to "j",
        "langle" to "〈", "rangle" to "〉", "checkmark" to "√", "amalg" to "⊔", "hbar" to "ħ", "triangleq" to "≡", "ast" to "*",
        "setminus" to "\\", "smallsetminus" to "\\", "star" to "*", "diamond" to "◇", "varnothing" to "Ø", "emptyset" to "Ø",
    )) put(name, getValue(name).copy(plain = plain))
}

/** Signs that stay above and below their limits in a formula of its own. The value says whether they do. */
internal val OPERATORS: Map<String, Operator> = buildMap {
    val signs = "sum ∑ prod ∏ coprod ∐ bigcup ⋃ bigcap ⋂ bigvee ⋁ bigwedge ⋀ bigoplus ⨁ bigotimes ⨂ bigodot ⨀ biguplus ⨄ bigsqcup ⨆"
    signs.split(' ').chunked(2).forEach { (name, sign) -> put(name, Operator(sign, isWord = false, hasLimits = true)) }
    "int ∫ iint ∬ iiint ∭ oint ∮ oiint ∯".split(' ').chunked(2)
        .forEach { (name, sign) -> put(name, Operator(sign, isWord = false, hasLimits = false)) }
    for (name in "lim max min sup inf det gcd Pr argmax argmin".split(' ')) put(name, Operator(name, isWord = true, hasLimits = true))
    put("limsup", Operator("lim sup", isWord = true, hasLimits = true))
    put("liminf", Operator("lim inf", isWord = true, hasLimits = true))
    for (
    name in (
        "sin cos tan cot sec csc arcsin arccos arctan sinh cosh tanh coth log ln lg exp arg deg dim ker hom lcm sgn " +
            "tr rank diag sech csch"
        ).split(' ')
    ) put(name, Operator(name, isWord = true, hasLimits = false))
}

internal val SPACES = mapOf(
    "," to 3 / 18f, "thinspace" to 3 / 18f, ":" to 4 / 18f, ">" to 4 / 18f, "medspace" to 4 / 18f, ";" to 5 / 18f,
    "thickspace" to 5 / 18f, "!" to -3 / 18f, "negthinspace" to -3 / 18f, " " to 0.25f, "enspace" to 0.5f, "quad" to 1f,
    "qquad" to 2f, "space" to 0.25f, "enskip" to 0.5f,
)

/** Commands that change nothing here, because the app decides about sizes and shows no labels. */
internal val IGNORED = setOf(
    "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle", "nonumber", "notag", "limits", "hline", "toprule",
    "midrule", "bottomrule", "normalsize", "small", "large", "Large", "rm", "it", "bf", "cal", "allowbreak", "nobreak", "relax",
    "protect", "centering", "strut", "mathstrut", "displaylimits", "noindent",
)

/** The opposite of the sign that follows `\not`. */
internal val NEGATED = mapOf(
    "=" to "≠", "∈" to "∉", "⊂" to "⊄", "⊃" to "⊅", "⊆" to "⊈", "⊇" to "⊉", "≡" to "≢", "∼" to "≁", "≈" to "≉", "≅" to "≇",
    "<" to "≮", ">" to "≯", "≤" to "≰", "≥" to "≱", "∣" to "∤", "∥" to "∦", "∃" to "∄", "→" to "↛", "⇒" to "⇏", "∋" to "∌",
)

internal enum class Alphabet { DOUBLE, SCRIPT, FRAKTUR }

/** The letter in a special alphabet. The common ones have their own place in Unicode. */
internal fun letterIn(alphabet: Alphabet, letter: Char): String {
    val (special, upper, lower) = when (alphabet) {
        Alphabet.DOUBLE -> Triple("CℂHℍNℕPℙQℚRℝZℤ", 0x1D538, 0x1D552)
        Alphabet.SCRIPT -> Triple("BℬEℰFℱHℋIℐLℒMℳRℛeℯgℊoℴ", 0x1D49C, 0x1D4B6)
        Alphabet.FRAKTUR -> Triple("CℭHℌIℑRℜZℨ", 0x1D504, 0x1D51E)
    }
    special.chunked(2).find { it[0] == letter }?.let { return it.substring(1) }
    return when (letter) {
        in 'A'..'Z' -> String(Character.toChars(upper + (letter - 'A')))
        in 'a'..'z' -> String(Character.toChars(lower + (letter - 'a')))
        in '0'..'9' if alphabet == Alphabet.DOUBLE -> String(Character.toChars(0x1D7D8 + (letter - '0')))
        else -> letter.toString()
    }
}
