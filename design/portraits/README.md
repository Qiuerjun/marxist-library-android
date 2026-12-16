# 首页作者侧影

五幅头像使用 120 × 120 画布。暗红底色 `#7A2424` 和米白剪影 `#FFF4DE` 沿用启动图标的配色。马克思、列宁和毛泽东取自 [启动图标单色图层](../../app/src/main/res/drawable/ic_library_mono.xml)。恩格斯和罗莎·卢森堡为手绘路径，参考了 [恩格斯肖像](https://commons.wikimedia.org/wiki/File:Friedrich_Engels_portrait_%28cropped%29.jpg) 和 [罗莎·卢森堡肖像](https://commons.wikimedia.org/wiki/File:Rosa_Luxemburg.jpg)。

SVG 用于编辑。应用从 `app/src/main/res/drawable/portrait_*.xml` 加载对应的 VectorDrawable。修改时同步路径、分组变换和填充规则，并在首页 38 dp 的实际尺寸检查轮廓与留白。未绘制头像的作者使用姓名首字。
