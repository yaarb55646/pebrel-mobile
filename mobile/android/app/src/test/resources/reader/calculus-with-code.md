行，拿几道真的题来试，包含行内公式、块级公式、分式、积分、级数、根号。

---

## 第 1 题（极限）

求
$$\lim_{x\to 0}\frac{\sin x-x}{x^{3}}$$

**解**：用泰勒展开 $\sin x=x-\dfrac{x^{3}}{6}+\dfrac{x^{5}}{120}-\cdots$，代入得

$$\frac{\sin x-x}{x^{3}}=-\frac{1}{6}+\frac{x^{2}}{120}-\cdots \to -\frac{1}{6}$$

所以极限为 $-\dfrac{1}{6}$。

---

## 第 2 题（定积分）

求
$$I=\int_{0}^{\pi/2}\ln(\sin x)\,\mathrm{d}x$$

**解**：令 $x\to \dfrac{\pi}{2}-x$，得 $I=\int_{0}^{\pi/2}\ln(\cos x)\,\mathrm{d}x$，两式相加：

$$2I=\int_{0}^{\pi/2}\ln(\sin x\cos x)\,\mathrm{d}x=\int_{0}^{\pi/2}\ln\!\left(\frac{\sin 2x}{2}\right)\mathrm{d}x$$

其中 $\int_0^{\pi/2}\ln(\sin 2x)\,\mathrm{d}x=\dfrac{1}{2}\int_0^{\pi}\ln(\sin u)\,\mathrm{d}u=I$，于是

$$2I=I-\frac{\pi}{2}\ln 2 \quad\Longrightarrow\quad I=-\frac{\pi}{2}\ln 2$$

---

## 第 3 题（导数 / 幂指函数）

设 $f(x)=x^{x}\ (x>0)$，求 $f'(x)$。

**解**：两边取对数 $\ln f=x\ln x$，再对 $x$ 求导：

$$\frac{f'(x)}{f(x)}=\ln x+1 \quad\Longrightarrow\quad f'(x)=x^{x}\left(\ln x+1\right)$$

---

## 第 4 题（级数 + 参数积分）

求
$$J=\int_{0}^{1}\frac{\ln(1+x)}{1+x^{2}}\,\mathrm{d}x$$

**解**：令 $x=\tan t$，$t\in\left[0,\dfrac{\pi}{4}\right]$，则

$$J=\int_{0}^{\pi/4}\ln(1+\tan t)\,\mathrm{d}t,\qquad 1+\tan t=\frac{\sin t+\cos t}{\cos t}=\frac{\sqrt{2}\cos\left(t-\frac{\pi}{4}\right)}{\cos t}$$

拆开三项积分并用 $\int_0^{\pi/4}\ln(\tan t)\,\mathrm{d}t=-G$（$G$ 为 Catalan 常数）可化简，最终

$$J=\frac{\pi}{8}\ln 2$$

顺带一个经典结论作对照：$\displaystyle\sum_{n=1}^{\infty}\frac{1}{n^{2}}=\frac{\pi^{2}}{6}$。

---

现在重点看手机端这几个地方：

1. **`$$...$$` 块级公式**是不是居中、独立成块，还是原样吐出一堆 `$` 和 `\frac`、`\int` 源码
2. **行内的 $-\frac{1}{6}$** 有没有被渲染，还是美元符号直接露出来
3. **复杂排版**（`\dfrac`、`\int_{0}^{\pi/2}`、`\Longrightarrow`、`\left(\right)`、`\displaystyle`）会不会崩、错位或者变成问号
4. `\mathrm{d}x`、`\cdots`、`\sqrt{}` 这类会不会显示成乱码

告诉我实际长什么样——是根本没渲染（满屏反斜杠）、渲染了但错位、还是完全正常。