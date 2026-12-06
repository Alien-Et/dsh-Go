"""Exercise the existing Android sampler's OCR text expression on a local JVM."""
import re
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory


root = Path(__file__).resolve().parents[2]
sampler = root / 'app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/a11y/CompanionScreenSampler.kt'
# The Android read and privacy checks precede this assignment. Supply already recognized lines.
assignment = re.search(r'^\s*text = (.+)\n\s*method = "ocr"$', sampler.read_text(), re.MULTILINE)
if assignment is None:
    raise RuntimeError('Could not locate the sampled OCR text')

program = r'''
fun sampled(lines: List<String>): String = SAMPLER_EXPRESSION

fun main() {
    val longAscii = "a".repeat(3004)
    check(sampled(listOf(longAscii)) == longAscii.take(3000))
    check(sampled(listOf("first", "second")) == "first\nsecond")
    val pair = "\uD83D\uDC0B"
    val fits = "a".repeat(2998) + pair
    check(sampled(listOf(fits + "z")) == fits)
    val prefix = "a".repeat(2999)
    val clipped = sampled(listOf(prefix + pair))
    check(clipped == prefix) { "Expected 2999 complete UTF-16 units, got length ${clipped.length} ending U+%04X".format(clipped.last().code) }
    check(sampled(listOf("a".repeat(2998), pair)) == "a".repeat(2998) + "\n")
}
'''
with TemporaryDirectory() as directory:
    work = Path(directory)
    source = work / 'Sample.kt'
    source.write_text(program.replace('SAMPLER_EXPRESSION', assignment.group(1)))
    jar = work / 'sample.jar'
    subprocess.run(['kotlinc', str(source), '-include-runtime', '-d', str(jar)], check=True)
    subprocess.run(['java', '-jar', str(jar)], check=True)
