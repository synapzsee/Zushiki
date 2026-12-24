package com.example.engine

import com.example.model.CodeError
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Sandboxed rule-script compiler and evaluator for per-pixel styling and color
 * recognition rules. Uses a compact bytecode-like AST with an instruction budget
 * and cancellation checks so infinite loops or heavy expressions never freeze the UI.
 */
object RuleScriptSandbox {
  private const val MAX_INSTRUCTIONS_PER_PIXEL = 480
  private const val MAX_TOTAL_INSTRUCTIONS = 64_000_000L
  private const val MAX_STATEMENTS = 128

  data class ScriptPreset(
    val id: String,
    val title: String,
    val summary: String,
    val code: String,
  )

  val Presets = listOf(
    ScriptPreset(
      id = "dragon_crest",
      title = "Dragon Flag Zones",
      summary = "Turns red dragon pink, green field sky blue, white ivory, dark edges plum.",
      code = """
// Built-in variables: r, g, b, a (0..1), L, C, h (OKLCh)
// Spatial & masks: u, v (0..1), edge (0..1), dist (SDF px)
if (a < 0.08) {
  return;
}
if (edge > 0.36) {
  outR = 0.55; outG = 0.29; outB = 0.41;
  return;
}
if (r > g + 0.14 && r > b + 0.12) {
  // Dragon body -> pastel rose (#F7A8C8)
  outR = 0.97; outG = 0.66; outB = 0.78;
} else if (g > r + 0.08) {
  // Field green -> pastel sky (#BCE4F7)
  outR = 0.74; outG = 0.89; outB = 0.97;
} else if (L > 0.80) {
  // Ivory field -> cream (#FFF8FA)
  outR = 1.00; outG = 0.97; outB = 0.98;
} else if (C > 0.10 && h > 55 && h < 110) {
  // Gold crest -> warm plum highlight
  outR = 0.95; outG = 0.80; outB = 0.58;
} else {
  outR = 0.55; outG = 0.29; outB = 0.41;
}
      """.trimIndent(),
    ),
    ScriptPreset(
      id = "luma_posterize",
      title = "4-Band Luminance",
      summary = "Snaps pixels into 4 tonal steps toward the active palette.",
      code = """
if (a < 0.08) { return; }
let lum = luminance(r, g, b);
let edgeInk = step(0.45, edge);
if (edgeInk > 0.5) {
  outR = 0.22; outG = 0.14; outB = 0.20;
  return;
}
if (lum < 0.22) {
  outR = 0.55; outG = 0.29; outB = 0.41;
} else if (lum < 0.48) {
  outR = 0.97; outG = 0.66; outB = 0.78;
} else if (lum < 0.75) {
  outR = 0.74; outG = 0.89; outB = 0.97;
} else {
  outR = 1.00; outG = 0.97; outB = 0.98;
}
      """.trimIndent(),
    ),
    ScriptPreset(
      id = "sdf_rim",
      title = "SDF Rim Glow",
      summary = "Highlights outer silhouettes using the 1+JFA signed distance field.",
      code = """
if (a < 0.05) { return; }
// dist is negative inside opaque art, 0 right at the edge
let rim = smoothstep(-7.0, 0.0, dist);
let base = snap(r, g, b);
outR = mix(baseR, 1.00, rim * 0.75);
outG = mix(baseG, 0.96, rim * 0.75);
outB = mix(baseB, 0.98, rim * 0.75);
      """.trimIndent(),
    ),
    ScriptPreset(
      id = "split_compare",
      title = "Diagonal Duotone",
      summary = "Recolors top-left and bottom-right regions using u + v coordinates.",
      code = """
if (a < 0.08) { return; }
let lum = luminance(r, g, b);
let side = step(1.0, u + v);
if (side < 0.5) {
  outR = mix(0.55, 1.00, lum);
  outG = mix(0.29, 0.88, lum);
  outB = mix(0.41, 0.94, lum);
} else {
  outR = mix(0.18, 0.74, lum);
  outG = mix(0.32, 0.89, lum);
  outB = mix(0.48, 0.97, lum);
}
      """.trimIndent(),
    ),
  )

  internal enum class TokType {
    IDENT, NUMBER, LPAREN, RPAREN, LBRACE, RBRACE, COMMA, SEMI,
    EQ, EQEQ, BANGEQ, LT, LTE, GT, GTE, AND, OR, BANG,
    PLUS, MINUS, STAR, SLASH, EOF,
  }

  private class Token(val type: TokType, val text: String, val num: Float, val line: Int)

  private class ParseException(val line: Int, override val message: String) : RuntimeException(message)

  internal sealed class Expr {
    class Num(val v: Float) : Expr()
    class Var(val name: String, val line: Int) : Expr()
    class Unary(val op: TokType, val rhs: Expr) : Expr()
    class Binary(val op: TokType, val lhs: Expr, val rhs: Expr) : Expr()
    class Call(val name: String, val args: List<Expr>, val line: Int) : Expr()
  }

  internal sealed class Stmt {
    class Let(val name: String, val expr: Expr, val line: Int) : Stmt()
    class Assign(val name: String, val expr: Expr, val line: Int) : Stmt()
    class If(val cond: Expr, val thenBody: List<Stmt>, val elseBody: List<Stmt>?) : Stmt()
    class Return : Stmt()
  }

  class CompiledScript internal constructor(
    internal val stmts: List<Stmt>,
  )

  sealed class CompileResult {
    class Ok(val script: CompiledScript) : CompileResult()
    class Err(val error: CodeError) : CompileResult()
  }

  sealed class RunResult {
    class Ok(val pixels: IntArray, val elapsedMs: Float) : RunResult()
    class Err(val error: CodeError) : RunResult()
  }

  fun compile(source: String): CompileResult {
    if (source.isBlank()) {
      return CompileResult.Err(CodeError(1, "Script is empty. Pick a preset or write a rule."))
    }
    if (source.length > 16_000) {
      return CompileResult.Err(CodeError(1, "Script exceeds the 16 KB sandbox limit."))
    }
    return try {
      val tokens = tokenize(source)
      val stmts = Parser(tokens).parseProgram()
      CompileResult.Ok(CompiledScript(stmts))
    } catch (e: ParseException) {
      CompileResult.Err(CodeError(e.line, e.message))
    }
  }

  /**
   * Executes [script] across primitive image buffers with strict instruction
   * counting and cooperative cancellation.
   */
  fun execute(
    script: CompiledScript,
    srcPixels: IntArray,
    width: Int,
    height: Int,
    edges: FloatArray,
    sdf: FloatArray,
    palette: IntArray,
    isCancelled: () -> Boolean,
    pixelInfo: com.example.model.PixelGridInfo = com.example.model.PixelGridInfo(),
  ): RunResult {
    val startNs = System.nanoTime()
    val n = width * height
    val out = IntArray(n)
    val palL = FloatArray(palette.size)
    val palA = FloatArray(palette.size)
    val palB = FloatArray(palette.size)
    val palR = FloatArray(palette.size)
    val palG = FloatArray(palette.size)
    val palBl = FloatArray(palette.size)
    val labBuf = FloatArray(3)
    for (i in palette.indices) {
      val c = palette[i]
      palR[i] = ((c ushr 16) and 0xFF) / 255f
      palG[i] = ((c ushr 8) and 0xFF) / 255f
      palBl[i] = (c and 0xFF) / 255f
      ColorMath.argbToOklabInto(c, labBuf, 0)
      palL[i] = labBuf[0]
      palA[i] = labBuf[1]
      palB[i] = labBuf[2]
    }

    val env = HashMap<String, Float>(40)
    val invW = if (width > 1) 1f / (width - 1) else 0f
    val invH = if (height > 1) 1f / (height - 1) else 0f
    val inv255 = 1f / 255f
    val isPixArtF = if (pixelInfo.isPixelArt) 1f else 0f
    val pixBlockW = max(1, pixelInfo.blockWidth)
    val pixBlockH = max(1, pixelInfo.blockHeight)
    val pixBlockF = pixBlockW.toFloat()
    val gridWF = (if (pixelInfo.gridWidth > 0) pixelInfo.gridWidth else width).toFloat()
    val gridHF = (if (pixelInfo.gridHeight > 0) pixelInfo.gridHeight else height).toFloat()
    val uniqueColorsF = pixelInfo.uniqueOpaqueColors.toFloat()
    var totalInstructions = 0L

    try {
      for (y in 0 until height) {
        if ((y and 7) == 0 && isCancelled()) {
          return RunResult.Err(CodeError(null, "Execution cancelled."))
        }
        val row = y * width
        val v = y * invH
        val gyF = (y / pixBlockH).toFloat()
        for (x in 0 until width) {
          val i = row + x
          val px = srcPixels[i]
          val a = ((px ushr 24) and 0xFF) * inv255
          val r = ((px ushr 16) and 0xFF) * inv255
          val g = ((px ushr 8) and 0xFF) * inv255
          val b = (px and 0xFF) * inv255

          ColorMath.argbToOklabInto(px, labBuf, 0)
          val lVal = labBuf[0]
          val oa = labBuf[1]
          val ob = labBuf[2]
          val cVal = sqrt(oa * oa + ob * ob)
          var hVal = (atan2(ob.toDouble(), oa.toDouble()) * 180.0 / PI).toFloat()
          if (hVal < 0f) hVal += 360f

          // Pre-populate snap target lazily only when needed by script.
          env.clear()
          env["r"] = r
          env["g"] = g
          env["b"] = b
          env["a"] = a
          env["L"] = lVal
          env["C"] = cVal
          env["h"] = hVal
          env["x"] = x.toFloat()
          env["y"] = y.toFloat()
          env["gx"] = (x / pixBlockW).toFloat()
          env["gy"] = gyF
          env["u"] = x * invW
          env["v"] = v
          env["edge"] = if (i < edges.size) edges[i] else 0f
          env["dist"] = if (i < sdf.size) sdf[i] else 0f
          env["idx"] = i.toFloat()
          env["isPixelArt"] = isPixArtF
          env["pixelBlock"] = pixBlockF
          env["gridW"] = gridWF
          env["gridH"] = gridHF
          env["uniqueColors"] = uniqueColorsF
          env["outR"] = r
          env["outG"] = g
          env["outB"] = b
          env["outA"] = a

          if (palette.isNotEmpty()) {
            val bestIdx = ColorQuantizer.nearestIndexOklab(lVal, oa, ob, palL, palA, palB)
            env["baseR"] = palR[bestIdx]
            env["baseG"] = palG[bestIdx]
            env["baseB"] = palBl[bestIdx]
          } else {
            env["baseR"] = r
            env["baseG"] = g
            env["baseB"] = b
          }

          var budget = MAX_INSTRUCTIONS_PER_PIXEL
          execBlock(script.stmts, env, palR, palG, palBl, palL, palA, palB) {
            budget--
            totalInstructions++
            if (budget < 0) {
              throw ParseException(1, "Pixel instruction limit reached. Simplify expressions.")
            }
            if (totalInstructions > MAX_TOTAL_INSTRUCTIONS) {
              throw ParseException(1, "Script exceeded total time budget.")
            }
          }

          val or = ((env["outR"] ?: r).coerceIn(0f, 1f) * 255f).toInt()
          val og = ((env["outG"] ?: g).coerceIn(0f, 1f) * 255f).toInt()
          val ob2 = ((env["outB"] ?: b).coerceIn(0f, 1f) * 255f).toInt()
          val oa2 = ((env["outA"] ?: a).coerceIn(0f, 1f) * 255f).toInt()
          out[i] = (oa2 shl 24) or (or shl 16) or (og shl 8) or ob2
        }
      }
    } catch (e: ParseException) {
      return RunResult.Err(CodeError(e.line, e.message))
    }

    val ms = (System.nanoTime() - startNs) / 1_000_000f
    return RunResult.Ok(out, ms)
  }

  private fun execBlock(
    stmts: List<Stmt>,
    env: HashMap<String, Float>,
    palR: FloatArray,
    palG: FloatArray,
    palBl: FloatArray,
    palL: FloatArray,
    palA: FloatArray,
    palB: FloatArray,
    tick: () -> Unit,
  ): Boolean {
    for (stmt in stmts) {
      tick()
      when (stmt) {
        is Stmt.Let -> {
          if (env.size > 64) {
            throw ParseException(stmt.line, "Too many local variables (limit 64).")
          }
          env[stmt.name] = evalExpr(stmt.expr, env, palR, palG, palBl, palL, palA, palB, tick)
        }
        is Stmt.Assign -> {
          env[stmt.name] = evalExpr(stmt.expr, env, palR, palG, palBl, palL, palA, palB, tick)
        }
        is Stmt.If -> {
          val cond = evalExpr(stmt.cond, env, palR, palG, palBl, palL, palA, palB, tick)
          val branch = if (cond != 0f) stmt.thenBody else stmt.elseBody
          if (branch != null && execBlock(branch, env, palR, palG, palBl, palL, palA, palB, tick)) {
            return true
          }
        }
        is Stmt.Return -> return true
      }
    }
    return false
  }

  private fun evalExpr(
    expr: Expr,
    env: HashMap<String, Float>,
    palR: FloatArray,
    palG: FloatArray,
    palBl: FloatArray,
    palL: FloatArray,
    palA: FloatArray,
    palB: FloatArray,
    tick: () -> Unit,
  ): Float {
    tick()
    return when (expr) {
      is Expr.Num -> expr.v
      is Expr.Var -> env[expr.name]
        ?: throw ParseException(expr.line, "Unknown variable '${expr.name}'.")
      is Expr.Unary -> {
        val v = evalExpr(expr.rhs, env, palR, palG, palBl, palL, palA, palB, tick)
        when (expr.op) {
          TokType.MINUS -> -v
          TokType.BANG -> if (v == 0f) 1f else 0f
          else -> v
        }
      }
      is Expr.Binary -> {
        if (expr.op == TokType.AND) {
          val l = evalExpr(expr.lhs, env, palR, palG, palBl, palL, palA, palB, tick)
          return if (l == 0f) 0f else if (evalExpr(expr.rhs, env, palR, palG, palBl, palL, palA, palB, tick) != 0f) 1f else 0f
        }
        if (expr.op == TokType.OR) {
          val l = evalExpr(expr.lhs, env, palR, palG, palBl, palL, palA, palB, tick)
          return if (l != 0f) 1f else if (evalExpr(expr.rhs, env, palR, palG, palBl, palL, palA, palB, tick) != 0f) 1f else 0f
        }
        val l = evalExpr(expr.lhs, env, palR, palG, palBl, palL, palA, palB, tick)
        val r = evalExpr(expr.rhs, env, palR, palG, palBl, palL, palA, palB, tick)
        when (expr.op) {
          TokType.PLUS -> l + r
          TokType.MINUS -> l - r
          TokType.STAR -> l * r
          TokType.SLASH -> if (abs(r) < 1e-6f) 0f else l / r
          TokType.LT -> if (l < r) 1f else 0f
          TokType.LTE -> if (l <= r) 1f else 0f
          TokType.GT -> if (l > r) 1f else 0f
          TokType.GTE -> if (l >= r) 1f else 0f
          TokType.EQEQ -> if (abs(l - r) < 1e-5f) 1f else 0f
          TokType.BANGEQ -> if (abs(l - r) >= 1e-5f) 1f else 0f
          else -> 0f
        }
      }
      is Expr.Call -> {
        val args = FloatArray(expr.args.size) { i ->
          evalExpr(expr.args[i], env, palR, palG, palBl, palL, palA, palB, tick)
        }
        when (expr.name) {
          "luminance" -> {
            if (args.size != 3) throw ParseException(expr.line, "luminance(r, g, b) expects 3 arguments.")
            0.2126f * args[0] + 0.7152f * args[1] + 0.0722f * args[2]
          }
          "clamp" -> {
            if (args.size != 3) throw ParseException(expr.line, "clamp(v, lo, hi) expects 3 arguments.")
            args[0].coerceIn(args[1], args[2])
          }
          "mix" -> {
            if (args.size != 3) throw ParseException(expr.line, "mix(a, b, t) expects 3 arguments.")
            val t = args[2].coerceIn(0f, 1f)
            args[0] * (1f - t) + args[1] * t
          }
          "step" -> {
            if (args.size != 2) throw ParseException(expr.line, "step(edge, x) expects 2 arguments.")
            if (args[1] < args[0]) 0f else 1f
          }
          "smoothstep" -> {
            if (args.size != 3) throw ParseException(expr.line, "smoothstep(e0, e1, x) expects 3 arguments.")
            val denom = args[1] - args[0]
            if (abs(denom) < 1e-6f) 0f else {
              val t = ((args[2] - args[0]) / denom).coerceIn(0f, 1f)
              t * t * (3f - 2f * t)
            }
          }
          "abs" -> {
            if (args.size != 1) throw ParseException(expr.line, "abs(x) expects 1 argument.")
            abs(args[0])
          }
          "min" -> {
            if (args.size != 2) throw ParseException(expr.line, "min(a, b) expects 2 arguments.")
            min(args[0], args[1])
          }
          "max" -> {
            if (args.size != 2) throw ParseException(expr.line, "max(a, b) expects 2 arguments.")
            max(args[0], args[1])
          }
          "sqrt" -> {
            if (args.size != 1) throw ParseException(expr.line, "sqrt(x) expects 1 argument.")
            sqrt(max(0f, args[0]))
          }
          "snap" -> {
            if (args.size != 3) throw ParseException(expr.line, "snap(r, g, b) expects 3 arguments.")
            if (palL.isEmpty()) 0f else {
              val rgb = ColorMath.argb(
                255,
                (args[0].coerceIn(0f, 1f) * 255f).toInt(),
                (args[1].coerceIn(0f, 1f) * 255f).toInt(),
                (args[2].coerceIn(0f, 1f) * 255f).toInt(),
              )
              val buf = FloatArray(3)
              ColorMath.argbToOklabInto(rgb, buf, 0)
              val best = ColorQuantizer.nearestIndexOklab(buf[0], buf[1], buf[2], palL, palA, palB)
              env["baseR"] = palR[best]
              env["baseG"] = palG[best]
              env["baseB"] = palBl[best]
              best.toFloat()
            }
          }
          "ciede" -> {
            if (args.size != 6) throw ParseException(expr.line, "ciede(r1,g1,b1,r2,g2,b2) expects 6 arguments.")
            val c1 = ColorMath.argb(255, (args[0].coerceIn(0f, 1f) * 255f).toInt(), (args[1].coerceIn(0f, 1f) * 255f).toInt(), (args[2].coerceIn(0f, 1f) * 255f).toInt())
            val c2 = ColorMath.argb(255, (args[3].coerceIn(0f, 1f) * 255f).toInt(), (args[4].coerceIn(0f, 1f) * 255f).toInt(), (args[5].coerceIn(0f, 1f) * 255f).toInt())
            ColorMath.ciede2000Argb(c1, c2).toFloat()
          }
          else -> throw ParseException(expr.line, "Unknown function '${expr.name}'.")
        }
      }
    }
  }

  private fun tokenize(src: String): List<Token> {
    val tokens = ArrayList<Token>()
    var i = 0
    var line = 1
    while (i < src.length) {
      val ch = src[i]
      when {
        ch == '\n' -> { line++; i++ }
        ch.isWhitespace() -> i++
        ch == '/' && i + 1 < src.length && src[i + 1] == '/' -> {
          while (i < src.length && src[i] != '\n') i++
        }
        ch == '(' -> { tokens.add(Token(TokType.LPAREN, "(", 0f, line)); i++ }
        ch == ')' -> { tokens.add(Token(TokType.RPAREN, ")", 0f, line)); i++ }
        ch == '{' -> { tokens.add(Token(TokType.LBRACE, "{", 0f, line)); i++ }
        ch == '}' -> { tokens.add(Token(TokType.RBRACE, "}", 0f, line)); i++ }
        ch == ',' -> { tokens.add(Token(TokType.COMMA, ",", 0f, line)); i++ }
        ch == ';' -> { tokens.add(Token(TokType.SEMI, ";", 0f, line)); i++ }
        ch == '+' -> { tokens.add(Token(TokType.PLUS, "+", 0f, line)); i++ }
        ch == '-' -> { tokens.add(Token(TokType.MINUS, "-", 0f, line)); i++ }
        ch == '*' -> { tokens.add(Token(TokType.STAR, "*", 0f, line)); i++ }
        ch == '/' -> { tokens.add(Token(TokType.SLASH, "/", 0f, line)); i++ }
        ch == '=' && i + 1 < src.length && src[i + 1] == '=' -> {
          tokens.add(Token(TokType.EQEQ, "==", 0f, line)); i += 2
        }
        ch == '=' -> { tokens.add(Token(TokType.EQ, "=", 0f, line)); i++ }
        ch == '!' && i + 1 < src.length && src[i + 1] == '=' -> {
          tokens.add(Token(TokType.BANGEQ, "!=", 0f, line)); i += 2
        }
        ch == '!' -> { tokens.add(Token(TokType.BANG, "!", 0f, line)); i++ }
        ch == '<' && i + 1 < src.length && src[i + 1] == '=' -> {
          tokens.add(Token(TokType.LTE, "<=", 0f, line)); i += 2
        }
        ch == '<' -> { tokens.add(Token(TokType.LT, "<", 0f, line)); i++ }
        ch == '>' && i + 1 < src.length && src[i + 1] == '=' -> {
          tokens.add(Token(TokType.GTE, ">=", 0f, line)); i += 2
        }
        ch == '>' -> { tokens.add(Token(TokType.GT, ">", 0f, line)); i++ }
        ch == '&' && i + 1 < src.length && src[i + 1] == '&' -> {
          tokens.add(Token(TokType.AND, "&&", 0f, line)); i += 2
        }
        ch == '|' && i + 1 < src.length && src[i + 1] == '|' -> {
          tokens.add(Token(TokType.OR, "||", 0f, line)); i += 2
        }
        ch.isDigit() || (ch == '.' && i + 1 < src.length && src[i + 1].isDigit()) -> {
          val start = i
          while (i < src.length && (src[i].isDigit() || src[i] == '.')) i++
          val text = src.substring(start, i)
          val value = text.toFloatOrNull() ?: throw ParseException(line, "Invalid number '$text'.")
          tokens.add(Token(TokType.NUMBER, text, value, line))
        }
        ch.isLetter() || ch == '_' -> {
          val start = i
          while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
          tokens.add(Token(TokType.IDENT, src.substring(start, i), 0f, line))
        }
        else -> throw ParseException(line, "Unexpected character '$ch'.")
      }
    }
    tokens.add(Token(TokType.EOF, "", 0f, line))
    return tokens
  }

  private class Parser(private val tokens: List<Token>) {
    private var pos = 0
    private var stmtCount = 0

    private fun peek(): Token = tokens[pos]
    private fun advance(): Token = tokens[pos++]
    private fun match(type: TokType): Boolean {
      if (peek().type == type) {
        pos++
        return true
      }
      return false
    }
    private fun expect(type: TokType, msg: String): Token {
      val t = peek()
      if (t.type != type) throw ParseException(t.line, msg)
      pos++
      return t
    }

    fun parseProgram(): List<Stmt> {
      val list = ArrayList<Stmt>()
      while (peek().type != TokType.EOF) {
        list.add(parseStmt())
      }
      return list
    }

    private fun parseBlock(): List<Stmt> {
      expect(TokType.LBRACE, "Expected '{' to open block.")
      val list = ArrayList<Stmt>()
      while (peek().type != TokType.RBRACE && peek().type != TokType.EOF) {
        list.add(parseStmt())
      }
      expect(TokType.RBRACE, "Expected '}' to close block.")
      return list
    }

    private fun parseStmt(): Stmt {
      stmtCount++
      if (stmtCount > MAX_STATEMENTS) {
        throw ParseException(peek().line, "Too many statements (limit $MAX_STATEMENTS).")
      }
      val t = peek()
      if (t.type == TokType.IDENT && t.text == "if") {
        advance()
        expect(TokType.LPAREN, "Expected '(' after if.")
        val cond = parseOr()
        expect(TokType.RPAREN, "Expected ')' after condition.")
        val thenBody = parseBlock()
        val elseBody = if (peek().type == TokType.IDENT && peek().text == "else") {
          advance()
          if (peek().type == TokType.IDENT && peek().text == "if") {
            listOf(parseStmt())
          } else {
            parseBlock()
          }
        } else null
        return Stmt.If(cond, thenBody, elseBody)
      }
      if (t.type == TokType.IDENT && t.text == "return") {
        advance()
        match(TokType.SEMI)
        return Stmt.Return()
      }
      if (t.type == TokType.IDENT && t.text == "let") {
        advance()
        val nameTok = expect(TokType.IDENT, "Expected variable name after let.")
        expect(TokType.EQ, "Expected '=' after variable name '${nameTok.text}'.")
        val expr = parseOr()
        expect(TokType.SEMI, "Expected ';' after declaration.")
        return Stmt.Let(nameTok.text, expr, nameTok.line)
      }
      if (t.type == TokType.IDENT) {
        val nameTok = advance()
        expect(TokType.EQ, "Expected '=' after '${nameTok.text}'.")
        val expr = parseOr()
        expect(TokType.SEMI, "Expected ';' after assignment.")
        return Stmt.Assign(nameTok.text, expr, nameTok.line)
      }
      throw ParseException(t.line, "Unexpected token '${t.text}'.")
    }

    private fun parseOr(): Expr {
      var left = parseAnd()
      while (match(TokType.OR)) {
        left = Expr.Binary(TokType.OR, left, parseAnd())
      }
      return left
    }

    private fun parseAnd(): Expr {
      var left = parseCmp()
      while (match(TokType.AND)) {
        left = Expr.Binary(TokType.AND, left, parseCmp())
      }
      return left
    }

    private fun parseCmp(): Expr {
      var left = parseAdd()
      while (peek().type == TokType.LT || peek().type == TokType.LTE ||
        peek().type == TokType.GT || peek().type == TokType.GTE ||
        peek().type == TokType.EQEQ || peek().type == TokType.BANGEQ
      ) {
        val op = advance().type
        left = Expr.Binary(op, left, parseAdd())
      }
      return left
    }

    private fun parseAdd(): Expr {
      var left = parseMul()
      while (peek().type == TokType.PLUS || peek().type == TokType.MINUS) {
        val op = advance().type
        left = Expr.Binary(op, left, parseMul())
      }
      return left
    }

    private fun parseMul(): Expr {
      var left = parseUnary()
      while (peek().type == TokType.STAR || peek().type == TokType.SLASH) {
        val op = advance().type
        left = Expr.Binary(op, left, parseUnary())
      }
      return left
    }

    private fun parseUnary(): Expr {
      if (peek().type == TokType.MINUS || peek().type == TokType.BANG) {
        val op = advance().type
        return Expr.Unary(op, parseUnary())
      }
      return parsePrimary()
    }

    private fun parsePrimary(): Expr {
      val t = peek()
      return when (t.type) {
        TokType.NUMBER -> {
          advance()
          Expr.Num(t.num)
        }
        TokType.LPAREN -> {
          advance()
          val inner = parseOr()
          expect(TokType.RPAREN, "Expected ')'.")
          inner
        }
        TokType.IDENT -> {
          advance()
          if (match(TokType.LPAREN)) {
            val args = ArrayList<Expr>()
            if (peek().type != TokType.RPAREN) {
              args.add(parseOr())
              while (match(TokType.COMMA)) {
                args.add(parseOr())
              }
            }
            expect(TokType.RPAREN, "Expected ')' after arguments.")
            Expr.Call(t.text, args, t.line)
          } else {
            Expr.Var(t.text, t.line)
          }
        }
        else -> throw ParseException(t.line, "Expected expression, found '${t.text}'.")
      }
    }
  }
}
