package com.ebs.biocrop.service;

import com.ebs.biocrop.dto.response.PublicProductResponse;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Renders fast, responsive, SEO-complete SSR HTML landing pages for /product/* routes
 * styled to match the EBS Krishi Dukaan storefront (AppColors + TopInfoBar + MainNavHeader + PurchaseCard + Tabs + WebFooter).
 */
public final class ProductLandingPageRenderer {

    private static final Pattern SCRIPT_TAG = Pattern.compile("(?is)<(script|iframe|object|embed|style)[^>]*>.*?</\\1>");
    private static final Pattern SELF_CLOSING_DANGEROUS = Pattern.compile("(?is)<(script|iframe|object|embed|link|meta)[^>]*>");
    private static final Pattern EVENT_HANDLERS = Pattern.compile("(?i)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)");
    private static final Pattern JS_URI = Pattern.compile("(?i)javascript\\s*:");

    private ProductLandingPageRenderer() {}

    public static String render(PublicProductResponse dto, String canonical, String jsonLd, ObjectMapper objectMapper) {
        String brand = notBlank(dto.brandName(), "Essential BioCrop Science");
        String titleText = notBlank(dto.title(), "Agricultural Product");
        String pageTitle = titleText + " | EBS Krishi Dukaan";

        String rawDesc = dto.description() != null && !dto.description().isBlank()
                ? dto.description().replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim()
                : "Buy 100% genuine " + titleText + " direct from " + brand + " at EBS Krishi Dukaan. Fast pan-India delivery.";
        String metaDesc = rawDesc.length() > 160 ? rawDesc.substring(0, 157) + "..." : rawDesc;

        String ogImage = "https://ebskrishidukaan.com/icons/Icon-512.png";
        List<PublicProductResponse.ProductImageUrls> images = dto.productImages() != null ? dto.productImages() : List.of();
        if (!images.isEmpty()) {
            String cand = notBlank(images.get(0).midUrl(), images.get(0).lowUrl());
            if (!cand.isBlank()) ogImage = cand;
        }

        List<PublicProductResponse.PublicVariant> variants = dto.variants() != null ? dto.variants() : List.of();
        PublicProductResponse.PublicVariant defaultVar = variants.stream()
                .filter(v -> Boolean.TRUE.equals(v.isDefault()))
                .findFirst()
                .orElse(variants.isEmpty() ? null : variants.get(0));

        double price = defaultVar != null && defaultVar.displayRate() != null ? defaultVar.displayRate() : 0.0;
        double mrp = defaultVar != null && defaultVar.printedMrp() != null ? defaultVar.printedMrp() : price;
        double savings = Math.max(0.0, mrp - price);
        int discountPct = (mrp > price && mrp > 0) ? (int) Math.round((savings / mrp) * 100.0) : 0;
        boolean inStock = Boolean.TRUE.equals(dto.isAvailable()) && (defaultVar == null || defaultVar.stock() == null || defaultVar.stock() > 0);
        String catLabel = (dto.categoryId() != null && !dto.categoryId().isBlank()) ? "AGRI INPUT" : "CROP CARE";

        String productJson = "{}";
        try {
            productJson = objectMapper.writeValueAsString(dto).replace("</", "<\\/");
        } catch (Exception ignored) {}

        StringBuilder sb = new StringBuilder(16384);
        sb.append("<!DOCTYPE html><html lang=\"en-IN\"><head><meta charset=\"UTF-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(esc(pageTitle)).append("</title>")
                .append("<meta name=\"description\" content=\"").append(esc(metaDesc)).append("\">")
                .append("<meta name=\"geo.region\" content=\"IN\">")
                .append("<meta name=\"geo.placename\" content=\"India\">")
                .append("<link rel=\"canonical\" href=\"").append(esc(canonical)).append("\">")
                .append("<link rel=\"alternate\" hreflang=\"en-IN\" href=\"").append(esc(canonical)).append("\">")
                .append("<link rel=\"icon\" type=\"image/png\" href=\"/favicon.png\">")
                .append("<meta property=\"og:type\" content=\"product\">")
                .append("<meta property=\"og:locale\" content=\"en_IN\">")
                .append("<meta property=\"og:site_name\" content=\"EBS Krishi Dukaan\">")
                .append("<meta property=\"og:title\" content=\"").append(esc(pageTitle)).append("\">")
                .append("<meta property=\"og:description\" content=\"").append(esc(metaDesc)).append("\">")
                .append("<meta property=\"og:url\" content=\"").append(esc(canonical)).append("\">")
                .append("<meta property=\"og:image\" content=\"").append(esc(ogImage)).append("\">")
                .append("<meta name=\"twitter:card\" content=\"summary_large_image\">")
                .append("<meta name=\"twitter:title\" content=\"").append(esc(pageTitle)).append("\">")
                .append("<meta name=\"twitter:description\" content=\"").append(esc(metaDesc)).append("\">")
                .append("<meta name=\"twitter:image\" content=\"").append(esc(ogImage)).append("\">");
        if (jsonLd != null && !jsonLd.isBlank()) {
            sb.append("<script type=\"application/ld+json\">").append(jsonLd).append("</script>");
        }

        // Exact EBS Krishi Dukaan design tokens (AppColors) inline for <300ms zero-blocking render
        sb.append("<style>")
                .append(":root{--crimson:#A61E22;--crimson-dark:#801417;--top-red:#C81E1E;--green:#2F7D32;--green-dark:#1B5E20;--light-green:#E8F5E9;--soft-rose:#F8E8E8;--bg:#FFF8F6;--border:#E7D8D5;--text:#1C1917;--text2:#57534E;--muted:#78716C;--amber:#F59E0B;--footer:#1F1D1B}")
                .append("*{box-sizing:border-box;margin:0;padding:0}")
                .append("body{font-family:'Mukta',-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;background:var(--bg);color:var(--text);line-height:1.5}")
                .append("a{color:inherit;text-decoration:none}")
                // TopInfoBar
                .append(".topbar{background:var(--top-red);color:#fff;font-size:12px;font-weight:600;padding:7px 16px}")
                .append(".topbar-in{max-width:1440px;margin:0 auto;display:flex;align-items:center;justify-content:space-between;gap:16px}")
                .append(".topbar-msg{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}")
                .append(".topbar-links{display:flex;align-items:center;gap:14px;flex-shrink:0}")
                .append(".topbar-links a:hover{text-decoration:underline}")
                .append("@media(max-width:820px){.topbar-links{display:none}}")
                // MainNavHeader
                .append(".hdr{position:sticky;top:0;z-index:50;background:#fff;border-bottom:1px solid var(--border);box-shadow:0 2px 8px rgba(0,0,0,.04);padding:10px 16px}")
                .append(".hdr-in{max-width:1440px;margin:0 auto;display:flex;align-items:center;justify-content:space-between;gap:16px}")
                .append(".brand{display:flex;align-items:center;gap:10px;flex-shrink:0}")
                .append(".brand img{height:38px;width:auto;object-fit:contain}")
                .append(".brand-txt{display:flex;flex-direction:column;line-height:1.1}")
                .append(".brand-name{font-size:16px;font-weight:800;color:var(--crimson-dark)}")
                .append(".brand-sub{font-size:10.5px;font-weight:600;color:var(--green)}")
                .append(".search-form{flex:1;max-width:540px;display:flex;align-items:center;background:var(--bg);border:1.5px solid var(--border);border-radius:10px;padding:4px 6px 4px 12px}")
                .append(".search-form input{flex:1;border:0;background:transparent;outline:none;font-size:13.5px;color:var(--text)}")
                .append(".search-form button{background:var(--crimson);color:#fff;border:0;border-radius:8px;padding:7px 14px;font-size:12.5px;font-weight:700;cursor:pointer}")
                .append("@media(max-width:760px){.search-form{display:none}}")
                .append(".hdr-actions{display:flex;align-items:center;gap:8px;flex-shrink:0}")
                .append(".nav-pill{padding:7px 12px;border-radius:9px;font-size:13px;font-weight:700;border:1px solid var(--border);background:#fff;color:var(--text);display:inline-flex;align-items:center;gap:6px;transition:border-color .15s}")
                .append(".nav-pill:hover{border-color:var(--crimson);color:var(--crimson)}")
                .append(".nav-pill.cart{background:var(--soft-rose);border-color:#E5B8B9;color:var(--crimson-dark)}")
                .append(".cart-badge{background:var(--crimson);color:#fff;border-radius:999px;padding:1px 7px;font-size:11px;font-weight:800}")
                .append("@media(max-width:600px){.hide-sm{display:none}}")
                // Layout & Breadcrumb
                .append(".wrap{max-width:1320px;margin:0 auto;padding:14px 16px 40px}")
                .append(".crumb{font-size:12.5px;color:var(--text2);margin-bottom:14px;display:flex;flex-wrap:wrap;align-items:center;gap:6px}")
                .append(".crumb a{color:var(--crimson-dark);font-weight:600}")
                .append(".grid{display:grid;grid-template-columns:1.02fr 1fr;gap:24px;align-items:start}")
                .append("@media(max-width:860px){.grid{grid-template-columns:1fr;gap:16px}}")
                .append(".card{background:#fff;border:1px solid var(--border);border-radius:14px;padding:18px;box-shadow:0 3px 10px rgba(0,0,0,.035)}")
                // Gallery
                .append(".main-img-wrap{position:relative;width:100%;aspect-ratio:1/1;background:#fff;border:1px solid #F3E8E6;border-radius:12px;display:flex;align-items:center;justify-content:center;overflow:hidden}")
                .append(".main-img-wrap img{width:100%;height:100%;object-fit:contain;padding:10px}")
                .append(".img-disc{position:absolute;top:12px;left:12px;background:var(--crimson);color:#fff;font-size:12px;font-weight:800;padding:4px 10px;border-radius:8px}")
                .append(".thumbs{display:flex;gap:8px;margin-top:12px;overflow-x:auto;padding-bottom:4px}")
                .append(".thumb{width:64px;height:64px;border-radius:10px;border:2px solid var(--border);background:#fff;cursor:pointer;overflow:hidden;flex-shrink:0;padding:3px}")
                .append(".thumb.active{border-color:var(--crimson)}")
                .append(".thumb img{width:100%;height:100%;object-fit:contain}")
                // Purchase Card
                .append(".top-tags{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:8px;margin-bottom:10px}")
                .append(".cat-pill{background:var(--text);color:#fff;font-size:10.5px;font-weight:800;letter-spacing:.5px;padding:4px 10px;border-radius:6px}")
                .append(".brand-pill{background:var(--bg);border:1px solid var(--border);color:var(--crimson-dark);font-size:11.5px;font-weight:700;padding:4px 10px;border-radius:6px;display:inline-flex;align-items:center;gap:5px}")
                .append("h1{font-size:21px;font-weight:800;line-height:1.28;color:var(--text);margin-bottom:6px}")
                .append("@media(max-width:600px){h1{font-size:17.5px}}")
                .append(".tech{font-size:13.5px;color:var(--text2);margin-bottom:10px}")
                .append(".meta-row{display:flex;flex-wrap:wrap;align-items:center;gap:10px;margin-bottom:12px}")
                .append(".rating{display:inline-flex;align-items:center;gap:5px;font-size:12.5px;font-weight:700;background:#FFFBEB;border:1px solid #FDE68A;color:#92400E;padding:3px 9px;border-radius:7px}")
                .append(".rating .star{color:var(--amber)}")
                .append(".stock-pill{font-size:12px;font-weight:700;padding:3px 10px;border-radius:7px;background:var(--light-green);color:var(--green-dark)}")
                .append(".stock-pill.out{background:var(--soft-rose);color:var(--crimson-dark)}")
                .append(".price-box{background:var(--bg);border:1px solid var(--border);border-radius:12px;padding:12px 14px;margin-bottom:14px}")
                .append(".price-row{display:flex;align-items:baseline;gap:10px;flex-wrap:wrap}")
                .append(".price{font-size:28px;font-weight:800;color:var(--text)}")
                .append(".mrp{font-size:15.5px;color:var(--muted);text-decoration:line-through}")
                .append(".off{font-size:12.5px;font-weight:800;color:var(--crimson);background:var(--soft-rose);padding:2px 8px;border-radius:6px}")
                .append(".save-txt{font-size:12.5px;font-weight:700;color:var(--green-dark);margin-top:3px}")
                .append(".sec-lbl{font-size:13px;font-weight:800;color:var(--text);margin-bottom:8px}")
                .append(".vars{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:16px}")
                .append(".var-btn{border:1.5px solid var(--border);background:#fff;border-radius:10px;padding:9px 13px;cursor:pointer;text-align:left;min-width:104px;transition:all .15s}")
                .append(".var-btn.active{border-color:var(--green);background:var(--light-green);box-shadow:0 0 0 1px var(--green)}")
                .append(".var-lbl{display:block;font-size:13px;font-weight:800;color:var(--text)}")
                .append(".var-pr{display:block;font-size:12.5px;color:var(--green-dark);font-weight:700;margin-top:2px}")
                .append(".qty-row{display:flex;align-items:center;gap:12px;margin-bottom:16px}")
                .append(".qty-box{display:inline-flex;align-items:center;border:1.5px solid var(--border);border-radius:10px;overflow:hidden;background:#fff}")
                .append(".qty-box button{width:38px;height:38px;border:0;background:var(--bg);font-size:18px;font-weight:800;cursor:pointer;color:var(--text)}")
                .append(".qty-box span{min-width:38px;text-align:center;font-weight:800;font-size:15px}")
                .append(".cta-row{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin-bottom:10px}")
                .append(".btn{border:0;border-radius:10px;padding:13px 16px;font-size:15px;font-weight:800;cursor:pointer;display:inline-flex;align-items:center;justify-content:center;gap:8px}")
                .append(".btn-cart{background:#fff;border:2px solid var(--green);color:var(--green-dark)}")
                .append(".btn-cart:hover{background:var(--light-green)}")
                .append(".btn-buy{background:var(--crimson);color:#fff}")
                .append(".btn-buy:hover{background:var(--crimson-dark)}")
                .append(".btn-wa{width:100%;background:#128C7E;color:#fff;margin-bottom:14px;font-size:14px;padding:11px 16px}")
                .append(".trust{display:grid;grid-template-columns:repeat(3,1fr);gap:8px;padding-top:12px;border-top:1px solid var(--border);font-size:12px;color:var(--text2);text-align:center}")
                .append(".trust div{background:var(--bg);border:1px solid var(--border);padding:8px 6px;border-radius:8px;font-weight:700}")
                // Tabs & Specs
                .append(".tabs-card{margin-top:22px}")
                .append(".tab-bar{display:flex;gap:8px;border-bottom:1px solid var(--border);padding-bottom:12px;margin-bottom:14px;overflow-x:auto}")
                .append(".tab-btn{border:1px solid var(--border);background:var(--bg);color:var(--text2);padding:8px 16px;border-radius:9px;font-size:13.5px;font-weight:700;cursor:pointer;white-space:nowrap}")
                .append(".tab-btn.active{background:var(--crimson);border-color:var(--crimson);color:#fff}")
                .append(".tab-panel{display:none}")
                .append(".tab-panel.active{display:block}")
                .append(".desc-body{font-size:14.5px;color:var(--text2);line-height:1.7}")
                .append(".desc-body ul,.desc-body ol{padding-left:20px;margin:8px 0}")
                .append(".desc-body p{margin-bottom:8px}")
                .append(".spec-tbl{width:100%;border-collapse:collapse;margin-top:14px;font-size:13.5px}")
                .append(".spec-tbl th,.spec-tbl td{border:1px solid var(--border);padding:9px 12px;text-align:left}")
                .append(".spec-tbl th{background:var(--bg);color:var(--text);width:32%;font-weight:700}")
                // Mobile sticky bar
                .append(".mob-sticky{display:none}")
                .append("@media(max-width:760px){.wrap{padding-bottom:86px}.mob-sticky{display:flex;position:fixed;bottom:0;left:0;right:0;z-index:60;background:#fff;border-top:1px solid var(--border);padding:10px 12px;gap:10px;box-shadow:0 -4px 12px rgba(0,0,0,.08)}.mob-sticky .btn{flex:1;padding:11px 12px;font-size:14px}}")
                // WebFooter
                .append(".ftr{background:var(--footer);color:#E7E5E4;padding:36px 16px 24px;margin-top:28px}")
                .append(".ftr-in{max-width:1320px;margin:0 auto;display:grid;grid-template-columns:1.5fr 1fr 1fr 1.2fr;gap:24px}")
                .append("@media(max-width:820px){.ftr-in{grid-template-columns:1fr 1fr}}@media(max-width:520px){.ftr-in{grid-template-columns:1fr}}")
                .append(".ftr h3{font-size:14px;font-weight:800;color:#fff;margin-bottom:10px}")
                .append(".ftr p,.ftr a{font-size:13px;color:#A8A29E;display:block;margin-bottom:6px}")
                .append(".ftr a:hover{color:#fff}")
                .append(".ftr-bot{max-width:1320px;margin:20px auto 0;padding-top:14px;border-top:1px solid #2D2A28;font-size:12px;color:#78716C;display:flex;justify-content:space-between;flex-wrap:wrap;gap:8px}")
                .append(".toast{position:fixed;bottom:76px;left:50%;transform:translateX(-50%);background:var(--text);color:#fff;padding:11px 18px;border-radius:12px;font-size:14px;font-weight:700;display:none;z-index:99;box-shadow:0 8px 24px rgba(0,0,0,.22)}")
                .append(".toast a{color:#86EFAC;margin-left:10px;text-decoration:underline}")
                .append("</style>");

        // Async GA4 + Meta Pixel (never blocks rendering)
        sb.append("<script async src=\"https://www.googletagmanager.com/gtag/js?id=G-N9L7EN9BYK\"></script>")
                .append("<script>window.dataLayer=window.dataLayer||[];function gtag(){dataLayer.push(arguments);}gtag('js',new Date());gtag('config','G-N9L7EN9BYK');</script>")
                .append("<script>!function(f,b,e,v,n,t,s){if(f.fbq)return;n=f.fbq=function(){n.callMethod?n.callMethod.apply(n,arguments):n.queue.push(arguments)};if(!f._fbq)f._fbq=n;n.push=n;n.loaded=!0;n.version='2.0';n.queue=[];t=b.createElement(e);t.async=!0;t.src=v;s=b.getElementsByTagName(e)[0];s.parentNode.insertBefore(t,s)}(window,document,'script','https://connect.facebook.net/en_US/fbevents.js');fbq('init','29141587538874409');fbq('track','PageView');</script>")
                .append("</head><body>");

        // 1. TopInfoBar (#C81E1E)
        sb.append("<div class=\"topbar\"><div class=\"topbar-in\">")
                .append("<div class=\"topbar-msg\">100% Genuine Agricultural Products &bull; Direct from Essential BioCrop Science &bull; Fast Delivery Across India</div>")
                .append("<div class=\"topbar-links\">")
                .append("<a href=\"/be-a-partner\">Be a Partner</a>")
                .append("<a href=\"/sell-with-us\">Sell With Us</a>")
                .append("</div></div></div>");

        // 2. MainNavHeader
        sb.append("<header class=\"hdr\"><div class=\"hdr-in\">")
                .append("<a class=\"brand\" href=\"/\"><img src=\"/assets/assets/images/ebs_logo.png\" alt=\"EBS Krishi Dukaan\" onerror=\"this.src='/icons/Icon-192.png'\">")
                .append("<div class=\"brand-txt\"><span class=\"brand-name\">EBS Krishi Dukaan</span><span class=\"brand-sub\">Essential BioCrop Science</span></div></a>")
                .append("<form class=\"search-form\" onsubmit=\"var q=this.q.value.trim();if(q)window.location.href='/search/'+encodeURIComponent(q);return false;\">")
                .append("<input name=\"q\" type=\"search\" placeholder=\"Search insecticides, fungicides, bio-fertilizers...\" aria-label=\"Search products\">")
                .append("<button type=\"submit\">Search</button></form>")
                .append("<div class=\"hdr-actions\">")
                .append("<a class=\"nav-pill hide-sm\" href=\"/technical\">Technicals</a>")
                .append("<a class=\"nav-pill hide-sm\" href=\"/wishlist\">Wishlist</a>")
                .append("<a class=\"nav-pill cart\" href=\"/cart\">Cart <span class=\"cart-badge\" id=\"hdr-cart-count\">0</span></a>")
                .append("</div></div></header>");

        // 3. Breadcrumb & Main Product Grid
        sb.append("<main class=\"wrap\">")
                .append("<nav class=\"crumb\"><a href=\"/\">Home</a><span>&rsaquo;</span><span>").append(esc(titleText)).append("</span></nav>")
                .append("<div class=\"grid\">");

        // Left: Gallery Card
        sb.append("<section class=\"card\">")
                .append("<div class=\"main-img-wrap\">")
                .append("<img id=\"main-prod-img\" src=\"").append(esc(ogImage)).append("\" alt=\"").append(esc(titleText)).append("\">")
                .append("<span class=\"img-disc\" id=\"img-disc-badge\" style=\"").append(discountPct > 0 ? "" : "display:none").append("\">")
                .append(discountPct).append("% OFF</span>")
                .append("</div>");
        if (images.size() > 1) {
            sb.append("<div class=\"thumbs\" id=\"img-thumbs\">");
            for (int i = 0; i < images.size(); i++) {
                String imgUrl = notBlank(images.get(i).midUrl(), images.get(i).lowUrl());
                if (imgUrl.isBlank()) continue;
                sb.append("<button type=\"button\" class=\"thumb").append(i == 0 ? " active" : "")
                        .append("\" onclick=\"selectImg(this,'").append(esc(imgUrl)).append("')\">")
                        .append("<img src=\"").append(esc(imgUrl)).append("\" alt=\"").append(esc(titleText)).append("\" loading=\"lazy\"></button>");
            }
            sb.append("</div>");
        }
        sb.append("</section>");

        // Right: Purchase Section Card
        sb.append("<section class=\"card\">")
                .append("<div class=\"top-tags\">")
                .append("<span class=\"cat-pill\">").append(esc(catLabel)).append("</span>")
                .append("<a class=\"brand-pill\" href=\"/search/").append(esc(urlEncode(brand))).append("\">Brand: ").append(esc(brand)).append(" &rsaquo;</a>")
                .append("</div>")
                .append("<h1>").append(esc(titleText)).append("</h1>");
        if (dto.technicalName() != null && !dto.technicalName().isBlank()) {
            sb.append("<div class=\"tech\"><strong>Technical Composition:</strong> ").append(esc(dto.technicalName())).append("</div>");
        }
        sb.append("<div class=\"meta-row\">");
        if (dto.averageRating() != null && dto.averageRating() > 0) {
            long rev = dto.totalReviews() != null ? dto.totalReviews() : 0L;
            sb.append("<span class=\"rating\"><span class=\"star\">&#9733;</span> ")
                    .append(String.format(Locale.ROOT, "%.1f", dto.averageRating()))
                    .append(rev > 0 ? " (" + rev + " Farmer Reviews)" : "").append("</span>");
        }
        sb.append("<span class=\"stock-pill").append(inStock ? "" : " out").append("\" id=\"stock-pill\">")
                .append(inStock ? "In Stock &bull; Ready to Ship" : "Out of Stock").append("</span></div>");

        // Price Box
        sb.append("<div class=\"price-box\"><div class=\"price-row\">")
                .append("<span class=\"price\" id=\"disp-price\">&#8377;").append(Math.round(price)).append("</span>")
                .append("<span class=\"mrp\" id=\"disp-mrp\" style=\"").append(mrp > price ? "" : "display:none").append("\">&#8377;").append(Math.round(mrp)).append("</span>")
                .append("<span class=\"off\" id=\"disp-off\" style=\"").append(discountPct > 0 ? "" : "display:none").append("\">").append(discountPct).append("% OFF</span>")
                .append("</div>")
                .append("<div class=\"save-txt\" id=\"disp-save\" style=\"").append(savings > 0 ? "" : "display:none").append("\">You save &#8377;")
                .append(Math.round(savings)).append(" &bull; Inclusive of all taxes</div>")
                .append("</div>");

        if (!variants.isEmpty()) {
            sb.append("<div class=\"sec-lbl\">Select Pack Size</div><div class=\"vars\" id=\"var-list\">");
            for (int i = 0; i < variants.size(); i++) {
                PublicProductResponse.PublicVariant v = variants.get(i);
                String pack = notBlank(v.label(), (v.packSize() != null ? v.packSize() + (v.unit() != null ? " " + v.unit() : "") : "Standard"));
                double vp = v.displayRate() != null ? v.displayRate() : 0.0;
                boolean isSel = defaultVar != null && defaultVar.id() != null && defaultVar.id().equals(v.id());
                sb.append("<button type=\"button\" class=\"var-btn").append(isSel ? " active" : "")
                        .append("\" onclick=\"selectVariant(").append(i).append(",this)\">")
                        .append("<span class=\"var-lbl\">").append(esc(pack)).append("</span>")
                        .append("<span class=\"var-pr\">&#8377;").append(Math.round(vp)).append("</span>")
                        .append("</button>");
            }
            sb.append("</div>");
        }

        sb.append("<div class=\"qty-row\"><span class=\"sec-lbl\" style=\"margin:0\">Quantity</span>")
                .append("<div class=\"qty-box\">")
                .append("<button type=\"button\" onclick=\"chgQty(-1)\" aria-label=\"Decrease quantity\">-</button>")
                .append("<span id=\"qty-val\">1</span>")
                .append("<button type=\"button\" onclick=\"chgQty(1)\" aria-label=\"Increase quantity\">+</button>")
                .append("</div></div>");

        sb.append("<div class=\"cta-row\">")
                .append("<button type=\"button\" class=\"btn btn-cart\" onclick=\"addToCart(false)\">Add to Cart</button>")
                .append("<button type=\"button\" class=\"btn btn-buy\" onclick=\"addToCart(true)\">Buy Now</button>")
                .append("</div>")
                .append("<a class=\"btn btn-wa\" id=\"wa-btn\" target=\"_blank\" rel=\"noopener\" href=\"https://wa.me/919229712888?text=")
                .append(esc(urlEncode("Hi, I want to order " + titleText + " (" + canonical + ")")))
                .append("\">Order on WhatsApp</a>");

        sb.append("<div class=\"trust\"><div>100% Genuine</div><div>Pan-India Delivery</div><div>COD &amp; Online Pay</div></div>")
                .append("</section></div>");

        // 4. Tabs Section (Description & Specs / Delivery & Returns)
        String safeDescHtml = sanitizeDescription(dto.description());
        if (safeDescHtml.isBlank()) {
            safeDescHtml = "<p>" + esc(rawDesc) + "</p>";
        }
        sb.append("<section class=\"card tabs-card\">")
                .append("<div class=\"tab-bar\">")
                .append("<button type=\"button\" class=\"tab-btn active\" onclick=\"switchTab(0,this)\">Description &amp; Specifications</button>")
                .append("<button type=\"button\" class=\"tab-btn\" onclick=\"switchTab(1,this)\">Delivery &amp; Returns</button>")
                .append("</div>")
                .append("<div class=\"tab-panel active\" id=\"tab-0\">")
                .append("<div class=\"desc-body\">").append(safeDescHtml).append("</div>")
                .append("<table class=\"spec-tbl\"><tbody>")
                .append("<tr><th>Brand</th><td>").append(esc(brand)).append("</td></tr>");
        if (dto.technicalName() != null && !dto.technicalName().isBlank()) {
            sb.append("<tr><th>Technical Composition</th><td>").append(esc(dto.technicalName())).append("</td></tr>");
        }
        if (dto.sku() != null && !dto.sku().isBlank()) {
            sb.append("<tr><th>SKU</th><td>").append(esc(dto.sku())).append("</td></tr>");
        }
        if (dto.gst() != null) {
            sb.append("<tr><th>GST</th><td>").append(Math.round(dto.gst())).append("% (Included)</td></tr>");
        }
        sb.append("</tbody></table></div>")
                .append("<div class=\"tab-panel\" id=\"tab-1\"><div class=\"desc-body\">")
                .append("<p><strong>Pan-India Dispatch:</strong> Orders are dispatched directly from Essential BioCrop Science / authorized warehouses across India.</p>")
                .append("<p><strong>Payment Options:</strong> UPI, Cards, NetBanking, Partial Payment, and Cash on Delivery (COD) available.</p>")
                .append("<p><strong>Return Policy:</strong> ").append(esc(notBlank(dto.refundPolicy(), "7-day replacement for damaged or wrong items delivered."))).append("</p>")
                .append("</div></div></section></main>");

        // 5. Mobile Sticky Bottom Bar
        sb.append("<div class=\"mob-sticky\">")
                .append("<button type=\"button\" class=\"btn btn-cart\" onclick=\"addToCart(false)\">Add to Cart</button>")
                .append("<button type=\"button\" class=\"btn btn-buy\" onclick=\"addToCart(true)\">Buy Now</button>")
                .append("</div>");

        // 6. WebFooter (#1F1D1B)
        sb.append("<footer class=\"ftr\"><div class=\"ftr-in\">")
                .append("<div><h3>EBS Krishi Dukaan</h3><p>Direct agricultural inputs marketplace by Essential BioCrop Science, Bhopal, MP. 100% genuine crop protection &amp; nutrition delivered across India.</p></div>")
                .append("<div><h3>Shop</h3><a href=\"/\">All Products</a><a href=\"/technical\">Search by Technical</a><a href=\"/cart\">My Cart</a><a href=\"/wishlist\">Wishlist</a></div>")
                .append("<div><h3>Policies</h3><a href=\"/privacy-policy\">Privacy Policy</a><a href=\"/terms-and-conditions\">Terms &amp; Conditions</a><a href=\"/shipping-policy\">Shipping Policy</a><a href=\"/return-and-exchange-policy\">Return Policy</a></div>")
                .append("<div><h3>Customer Support</h3><p>Phone / WhatsApp: +91-9229712888</p><p>Bhopal, Madhya Pradesh, India</p><a href=\"/be-a-partner\">Be a Partner</a><a href=\"/sell-with-us\">Sell With Us</a></div>")
                .append("</div><div class=\"ftr-bot\"><span>&copy; 2026 Essential BioCrop Science (EBS Krishi Dukaan). All rights reserved.</span><span>Genuine Agri-Inputs Across India</span></div></footer>");

        sb.append("<div class=\"toast\" id=\"cart-toast\">Added to cart <a href=\"/cart\">View Cart &rarr;</a></div>");
        sb.append("<script id=\"ebs-product-data\" type=\"application/json\">").append(productJson).append("</script>");

        sb.append("<script>")
                .append("(function(){")
                .append("var CART_KEY='flutter.seller_website_cart_v1';")
                .append("var prod={};try{prod=JSON.parse(document.getElementById('ebs-product-data').textContent||'{}');}catch(e){}")
                .append("var vars=Array.isArray(prod.variants)?prod.variants:[];")
                .append("var selIdx=Math.max(0,vars.findIndex(function(v){return v&&v.isDefault;}));")
                .append("var qty=1;")
                .append("function readCart(){try{var raw=localStorage.getItem(CART_KEY);if(!raw)return[];var d=JSON.parse(raw);if(typeof d==='string')d=JSON.parse(d);return Array.isArray(d)?d:[];}catch(e){return[];}}")
                .append("function writeCart(list){try{localStorage.setItem(CART_KEY,JSON.stringify(JSON.stringify(list)));}catch(e){}}")
                .append("function refreshBadge(){var c=readCart().reduce(function(s,i){return s+(Number(i.quantity)||0);},0);var el=document.getElementById('hdr-cart-count');if(el)el.textContent=String(c);}")
                .append("refreshBadge();")
                .append("window.switchTab=function(idx,btn){document.querySelectorAll('.tab-btn').forEach(function(b){b.classList.remove('active');});document.querySelectorAll('.tab-panel').forEach(function(p){p.classList.remove('active');});if(btn)btn.classList.add('active');var p=document.getElementById('tab-'+idx);if(p)p.classList.add('active');};")
                .append("window.selectImg=function(btn,url){var m=document.getElementById('main-prod-img');if(m)m.src=url;document.querySelectorAll('#img-thumbs .thumb').forEach(function(b){b.classList.remove('active');});if(btn)btn.classList.add('active');};")
                .append("window.selectVariant=function(idx,btn){selIdx=idx;document.querySelectorAll('#var-list .var-btn').forEach(function(b){b.classList.remove('active');});if(btn)btn.classList.add('active');var v=vars[idx];if(!v)return;var p=Math.round(Number(v.displayRate)||0),m=Math.round(Number(v.printedMrp)||p),sav=Math.max(0,m-p),pct=m>p?Math.round((sav/m)*100):0;document.getElementById('disp-price').textContent='₹'+p;var me=document.getElementById('disp-mrp'),oe=document.getElementById('disp-off'),se=document.getElementById('disp-save'),ib=document.getElementById('img-disc-badge');if(m>p){me.textContent='₹'+m;me.style.display='';oe.textContent=pct+'% OFF';oe.style.display='';if(ib){ib.textContent=pct+'% OFF';ib.style.display='';}if(se){se.innerHTML='You save &#8377;'+sav+' &bull; Inclusive of all taxes';se.style.display='';}}else{me.style.display='none';oe.style.display='none';if(ib)ib.style.display='none';if(se)se.style.display='none';}var sp=document.getElementById('stock-pill');if(sp){var ok=(prod.isAvailable!==false)&&(v.stock==null||v.stock>0);sp.innerHTML=ok?'In Stock &bull; Ready to Ship':'Out of Stock';sp.className='stock-pill'+(ok?'':' out');}};")
                .append("window.chgQty=function(d){qty=Math.max(1,Math.min(99,qty+d));document.getElementById('qty-val').textContent=String(qty);};")
                .append("window.addToCart=function(goCart){var v=vars[selIdx];if(!v){window.location.href='/cart';return;}var list=readCart();var idx=list.findIndex(function(x){return x&&x.product&&x.variant&&x.product.id===prod.id&&x.variant.id===v.id;});if(idx>=0){list[idx].quantity=(Number(list[idx].quantity)||0)+qty;}else{list.push({product:prod,variant:v,quantity:qty});}writeCart(list);refreshBadge();try{if(window.fbq)fbq('track','AddToCart',{content_ids:[v.sku||prod.id],content_name:prod.title,content_type:'product',value:(Number(v.displayRate)||0)*qty,currency:'INR'});if(window.gtag)gtag('event','add_to_cart',{currency:'INR',value:(Number(v.displayRate)||0)*qty,items:[{item_id:v.sku||prod.id,item_name:prod.title,price:Number(v.displayRate)||0,quantity:qty}]});}catch(e){}if(goCart){window.location.href='/cart';return;}var t=document.getElementById('cart-toast');if(t){t.style.display='block';clearTimeout(window.__ebsToastT);window.__ebsToastT=setTimeout(function(){t.style.display='none';},3500);}};")
                .append("try{var dv=vars[selIdx]||{};var val=Number(dv.displayRate)||0;if(window.fbq)fbq('track','ViewContent',{content_ids:[dv.sku||prod.id],content_name:prod.title,content_type:'product',value:val,currency:'INR'});if(window.gtag)gtag('event','view_item',{currency:'INR',value:val,items:[{item_id:dv.sku||prod.id,item_name:prod.title,price:val}]});}catch(e){}")
                .append("})();")
                .append("</script></body></html>");

        return sb.toString();
    }

    private static String urlEncode(String s) {
        return java.net.URLEncoder.encode(s == null ? "" : s, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String sanitizeDescription(String html) {
        if (html == null || html.isBlank()) return "";
        String cleaned = SCRIPT_TAG.matcher(html).replaceAll("");
        cleaned = SELF_CLOSING_DANGEROUS.matcher(cleaned).replaceAll("");
        cleaned = EVENT_HANDLERS.matcher(cleaned).replaceAll("");
        cleaned = JS_URI.matcher(cleaned).replaceAll("");
        return cleaned.trim();
    }

    private static String notBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) return primary.trim();
        return fallback != null ? fallback.trim() : "";
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
