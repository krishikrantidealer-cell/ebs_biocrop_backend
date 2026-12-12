package com.ebs.biocrop.service;

import com.ebs.biocrop.dto.response.PublicProductResponse;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Renders fast, responsive, SEO-complete SSR HTML landing pages for /product/* routes
 * so both human visitors (e.g., Meta/Google Ads clicks) and crawlers load in <300ms.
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
        int discountPct = (mrp > price && mrp > 0) ? (int) Math.round(((mrp - price) / mrp) * 100.0) : 0;
        boolean inStock = Boolean.TRUE.equals(dto.isAvailable()) && (defaultVar == null || defaultVar.stock() == null || defaultVar.stock() > 0);

        String productJson = "{}";
        try {
            productJson = objectMapper.writeValueAsString(dto).replace("</", "<\\/");
        } catch (Exception ignored) {}

        StringBuilder sb = new StringBuilder(12288);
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

        // Inline critical CSS for instant (<300ms) first paint with zero external CSS blocking
        sb.append("<style>")
                .append("*{box-sizing:border-box;margin:0;padding:0}")
                .append("body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;background:#FDFBF7;color:#1A241E;line-height:1.5}")
                .append("a{color:inherit;text-decoration:none}")
                .append(".hdr{position:sticky;top:0;z-index:50;background:#fff;border-bottom:1px solid #E5EAE6;padding:10px 16px}")
                .append(".hdr-in{max-width:1180px;margin:0 auto;display:flex;align-items:center;justify-content:space-between;gap:12px}")
                .append(".brand{display:flex;align-items:center;gap:10px;font-weight:700;color:#1B4332;font-size:17px}")
                .append(".brand img{width:34px;height:34px;border-radius:8px}")
                .append(".hdr-actions{display:flex;align-items:center;gap:10px}")
                .append(".nav-btn{padding:8px 13px;border-radius:9px;font-size:13px;font-weight:600;background:#F1F6F3;color:#1B4332;display:inline-flex;align-items:center;gap:6px}")
                .append(".cart-badge{background:#1B4332;color:#fff;border-radius:999px;padding:1px 7px;font-size:11px;font-weight:700}")
                .append(".wrap{max-width:1180px;margin:0 auto;padding:16px}")
                .append(".crumb{font-size:12px;color:#5A6B61;margin-bottom:14px;display:flex;flex-wrap:wrap;gap:6px}")
                .append(".grid{display:grid;grid-template-columns:1fr 1fr;gap:28px;align-items:start}")
                .append("@media(max-width:820px){.grid{grid-template-columns:1fr;gap:18px}}")
                .append(".card{background:#fff;border:1px solid #E6EBE7;border-radius:16px;padding:16px}")
                .append(".main-img-box{width:100%;aspect-ratio:1/1;background:#FAF8F3;border-radius:12px;display:flex;align-items:center;justify-content:center;overflow:hidden}")
                .append(".main-img-box img{width:100%;height:100%;object-fit:contain}")
                .append(".thumbs{display:flex;gap:8px;margin-top:10px;overflow-x:auto;padding-bottom:4px}")
                .append(".thumb{width:62px;height:62px;border-radius:10px;border:2px solid #E5EAE6;background:#fff;cursor:pointer;overflow:hidden;flex-shrink:0;padding:2px}")
                .append(".thumb.active{border-color:#1B4332}")
                .append(".thumb img{width:100%;height:100%;object-fit:contain}")
                .append(".badges{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:10px}")
                .append(".pill{font-size:12px;font-weight:600;padding:4px 10px;border-radius:999px;background:#EAF4EE;color:#1B4332}")
                .append(".pill.out{background:#FDECEC;color:#B42318}")
                .append("h1{font-size:24px;line-height:1.28;color:#122119;margin-bottom:6px}")
                .append("@media(max-width:600px){h1{font-size:20px}}")
                .append(".tech{font-size:14px;color:#4B5E53;margin-bottom:10px}")
                .append(".rating{display:inline-flex;align-items:center;gap:6px;font-size:13px;font-weight:600;color:#1B4332;background:#F3F8F5;padding:4px 10px;border-radius:8px;margin-bottom:14px}")
                .append(".price-row{display:flex;align-items:baseline;gap:10px;flex-wrap:wrap;margin:6px 0 4px}")
                .append(".price{font-size:28px;font-weight:800;color:#1B4332}")
                .append(".mrp{font-size:16px;color:#7C8B82;text-decoration:line-through}")
                .append(".off{font-size:13px;font-weight:700;color:#15803D;background:#DCFCE7;padding:2px 8px;border-radius:6px}")
                .append(".tax-note{font-size:12px;color:#5A6B61;margin-bottom:16px}")
                .append(".sec-lbl{font-size:13px;font-weight:700;color:#23352B;margin-bottom:8px}")
                .append(".vars{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:16px}")
                .append(".var-btn{border:1.5px solid #D4DDD7;background:#fff;border-radius:10px;padding:9px 13px;cursor:pointer;text-align:left;min-width:96px;transition:border-color .15s,background .15s}")
                .append(".var-btn.active{border-color:#1B4332;background:#EFF7F2}")
                .append(".var-lbl{display:block;font-size:13px;font-weight:700;color:#122119}")
                .append(".var-pr{display:block;font-size:12px;color:#2D6A4F;font-weight:600;margin-top:2px}")
                .append(".qty-row{display:flex;align-items:center;gap:12px;margin-bottom:16px}")
                .append(".qty-box{display:inline-flex;align-items:center;border:1.5px solid #D4DDD7;border-radius:10px;overflow:hidden;background:#fff}")
                .append(".qty-box button{width:36px;height:36px;border:0;background:#F6F9F7;font-size:18px;font-weight:700;cursor:pointer;color:#1B4332}")
                .append(".qty-box span{min-width:36px;text-align:center;font-weight:700;font-size:15px}")
                .append(".cta-row{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin-bottom:10px}")
                .append(".btn{border:0;border-radius:12px;padding:13px 16px;font-size:15px;font-weight:700;cursor:pointer;display:inline-flex;align-items:center;justify-content:center;gap:8px}")
                .append(".btn-cart{background:#fff;border:2px solid #1B4332;color:#1B4332}")
                .append(".btn-buy{background:#1B4332;color:#fff}")
                .append(".btn-wa{width:100%;background:#128C7E;color:#fff;margin-bottom:14px;font-size:14px;padding:11px 16px}")
                .append(".trust{display:grid;grid-template-columns:repeat(3,1fr);gap:8px;padding-top:12px;border-top:1px solid #EEF2EF;font-size:12px;color:#3E4F45;text-align:center}")
                .append(".trust div{background:#F8FAF9;padding:8px 6px;border-radius:8px;font-weight:600}")
                .append(".desc-card{margin-top:22px}")
                .append(".desc-card h2{font-size:18px;color:#122119;margin-bottom:10px}")
                .append(".desc-body{font-size:14.5px;color:#2E3D34;line-height:1.68}")
                .append(".desc-body ul,.desc-body ol{padding-left:20px;margin:8px 0}")
                .append(".desc-body p{margin-bottom:8px}")
                .append(".toast{position:fixed;bottom:20px;left:50%;transform:translateX(-50%);background:#122119;color:#fff;padding:11px 18px;border-radius:12px;font-size:14px;font-weight:600;display:none;z-index:99;box-shadow:0 8px 24px rgba(0,0,0,.2)}")
                .append(".toast a{color:#86EFAC;margin-left:10px;text-decoration:underline}")
                .append("</style>");

        // Async GA4 + Meta Pixel (never blocks rendering)
        sb.append("<script async src=\"https://www.googletagmanager.com/gtag/js?id=G-N9L7EN9BYK\"></script>")
                .append("<script>window.dataLayer=window.dataLayer||[];function gtag(){dataLayer.push(arguments);}gtag('js',new Date());gtag('config','G-N9L7EN9BYK');</script>")
                .append("<script>!function(f,b,e,v,n,t,s){if(f.fbq)return;n=f.fbq=function(){n.callMethod?n.callMethod.apply(n,arguments):n.queue.push(arguments)};if(!f._fbq)f._fbq=n;n.push=n;n.loaded=!0;n.version='2.0';n.queue=[];t=b.createElement(e);t.async=!0;t.src=v;s=b.getElementsByTagName(e)[0];s.parentNode.insertBefore(t,s)}(window,document,'script','https://connect.facebook.net/en_US/fbevents.js');fbq('init','29141587538874409');fbq('track','PageView');</script>")
                .append("</head><body>");

        // Header
        sb.append("<header class=\"hdr\"><div class=\"hdr-in\">")
                .append("<a class=\"brand\" href=\"/\"><img src=\"/icons/Icon-192.png\" alt=\"EBS Krishi Dukaan\"><span>EBS Krishi Dukaan</span></a>")
                .append("<div class=\"hdr-actions\">")
                .append("<a class=\"nav-btn\" href=\"/\">All Products</a>")
                .append("<a class=\"nav-btn\" href=\"/cart\">Cart <span class=\"cart-badge\" id=\"hdr-cart-count\">0</span></a>")
                .append("</div></div></header>");

        // Breadcrumb & Main Product Grid
        sb.append("<main class=\"wrap\">")
                .append("<nav class=\"crumb\"><a href=\"/\">Home</a><span>/</span><span>").append(esc(titleText)).append("</span></nav>")
                .append("<div class=\"grid\">");

        // Left: Image Gallery
        sb.append("<section class=\"card\">")
                .append("<div class=\"main-img-box\"><img id=\"main-prod-img\" src=\"").append(esc(ogImage)).append("\" alt=\"").append(esc(titleText)).append("\"></div>");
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

        // Right: Details + Variants + Buy Actions
        sb.append("<section class=\"card\">")
                .append("<div class=\"badges\">")
                .append("<span class=\"pill\">").append(esc(brand)).append("</span>")
                .append("<span class=\"pill").append(inStock ? "" : " out").append("\" id=\"stock-pill\">")
                .append(inStock ? "In Stock" : "Out of Stock").append("</span>")
                .append("</div>")
                .append("<h1>").append(esc(titleText)).append("</h1>");
        if (dto.technicalName() != null && !dto.technicalName().isBlank()) {
            sb.append("<div class=\"tech\"><strong>Composition:</strong> ").append(esc(dto.technicalName())).append("</div>");
        }
        if (dto.averageRating() != null && dto.averageRating() > 0) {
            long rev = dto.totalReviews() != null ? dto.totalReviews() : 0L;
            sb.append("<div class=\"rating\">★ ").append(String.format(Locale.ROOT, "%.1f", dto.averageRating()))
                    .append(rev > 0 ? " (" + rev + " reviews)" : "").append("</div>");
        }

        sb.append("<div class=\"price-row\">")
                .append("<span class=\"price\" id=\"disp-price\">₹").append(Math.round(price)).append("</span>")
                .append("<span class=\"mrp\" id=\"disp-mrp\" style=\"").append(mrp > price ? "" : "display:none").append("\">₹").append(Math.round(mrp)).append("</span>")
                .append("<span class=\"off\" id=\"disp-off\" style=\"").append(discountPct > 0 ? "" : "display:none").append("\">").append(discountPct).append("% OFF</span>")
                .append("</div>")
                .append("<div class=\"tax-note\">Inclusive of all taxes • Genuine brand-direct supply</div>");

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
                        .append("<span class=\"var-pr\">₹").append(Math.round(vp)).append("</span>")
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
                .append(esc(java.net.URLEncoder.encode("Hi, I want to order " + titleText + " (" + canonical + ")", java.nio.charset.StandardCharsets.UTF_8)))
                .append("\">Order on WhatsApp</a>");

        sb.append("<div class=\"trust\"><div>100% Genuine</div><div>Pan-India Delivery</div><div>COD & Online Pay</div></div>")
                .append("</section></div>");

        // Description
        String safeDescHtml = sanitizeDescription(dto.description());
        if (safeDescHtml.isBlank()) {
            safeDescHtml = "<p>" + esc(rawDesc) + "</p>";
        }
        sb.append("<section class=\"card desc-card\"><h2>Product Details</h2><div class=\"desc-body\">")
                .append(safeDescHtml);
        if (dto.sku() != null && !dto.sku().isBlank()) {
            sb.append("<p style=\"margin-top:10px;color:#5A6B61;font-size:13px\"><strong>SKU:</strong> ").append(esc(dto.sku())).append("</p>");
        }
        if (dto.refundPolicy() != null && !dto.refundPolicy().isBlank()) {
            sb.append("<p style=\"color:#5A6B61;font-size:13px\"><strong>Return Policy:</strong> ").append(esc(dto.refundPolicy())).append("</p>");
        }
        sb.append("</div></section></main>");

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
                .append("window.selectImg=function(btn,url){var m=document.getElementById('main-prod-img');if(m)m.src=url;document.querySelectorAll('#img-thumbs .thumb').forEach(function(b){b.classList.remove('active');});if(btn)btn.classList.add('active');};")
                .append("window.selectVariant=function(idx,btn){selIdx=idx;document.querySelectorAll('#var-list .var-btn').forEach(function(b){b.classList.remove('active');});if(btn)btn.classList.add('active');var v=vars[idx];if(!v)return;var p=Math.round(Number(v.displayRate)||0),m=Math.round(Number(v.printedMrp)||p);document.getElementById('disp-price').textContent='₹'+p;var me=document.getElementById('disp-mrp'),oe=document.getElementById('disp-off');if(m>p){me.textContent='₹'+m;me.style.display='';oe.textContent=Math.round(((m-p)/m)*100)+'% OFF';oe.style.display='';}else{me.style.display='none';oe.style.display='none';}var sp=document.getElementById('stock-pill');if(sp){var ok=(prod.isAvailable!==false)&&(v.stock==null||v.stock>0);sp.textContent=ok?'In Stock':'Out of Stock';sp.className='pill'+(ok?'':' out');}};")
                .append("window.chgQty=function(d){qty=Math.max(1,Math.min(99,qty+d));document.getElementById('qty-val').textContent=String(qty);};")
                .append("window.addToCart=function(goCart){var v=vars[selIdx];if(!v){window.location.href='/cart';return;}var list=readCart();var idx=list.findIndex(function(x){return x&&x.product&&x.variant&&x.product.id===prod.id&&x.variant.id===v.id;});if(idx>=0){list[idx].quantity=(Number(list[idx].quantity)||0)+qty;}else{list.push({product:prod,variant:v,quantity:qty});}writeCart(list);refreshBadge();try{if(window.fbq)fbq('track','AddToCart',{content_ids:[v.sku||prod.id],content_name:prod.title,content_type:'product',value:(Number(v.displayRate)||0)*qty,currency:'INR'});if(window.gtag)gtag('event','add_to_cart',{currency:'INR',value:(Number(v.displayRate)||0)*qty,items:[{item_id:v.sku||prod.id,item_name:prod.title,price:Number(v.displayRate)||0,quantity:qty}]});}catch(e){}if(goCart){window.location.href='/cart';return;}var t=document.getElementById('cart-toast');if(t){t.style.display='block';clearTimeout(window.__ebsToastT);window.__ebsToastT=setTimeout(function(){t.style.display='none';},3500);}};")
                .append("try{var dv=vars[selIdx]||{};var val=Number(dv.displayRate)||0;if(window.fbq)fbq('track','ViewContent',{content_ids:[dv.sku||prod.id],content_name:prod.title,content_type:'product',value:val,currency:'INR'});if(window.gtag)gtag('event','view_item',{currency:'INR',value:val,items:[{item_id:dv.sku||prod.id,item_name:prod.title,price:val}]});}catch(e){}")
                .append("})();")
                .append("</script></body></html>");

        return sb.toString();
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
