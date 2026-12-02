-- Generated from the customer app demo files (demo_faq, demo_inclusions, demo_service_details).
-- Demo reviews and review counts are intentionally NOT seeded: they are not real customer reviews.

INSERT INTO faqs (category, question, answer, action, display_order) VALUES
 ('Frequently asked', 'Why was my booking cancelled?', 'A booking can be cancelled automatically if no expert is free, we could not reach you, or something unexpected came up. Anything you paid is refunded to your original payment source within 7 to 10 business days.', NULL, 1),
 ('Frequently asked', 'I have not received my refund', 'Wallet refunds are instant. Other payment methods can take up to 7 to 10 business days.', NULL, 2),
 ('Frequently asked', 'Why have I been charged a cancellation fee?', 'A fee can apply if a booking is cancelled close to the start time or after an expert has been assigned and set off. It covers the expert''s reserved time and travel.', 'chat', 3),
 ('Frequently asked', 'Why can''t I see any available slots?', 'Slots depend on expert availability in your area. If none show, it is likely high demand. Check again later or book for a future time.', 'book', 4),
 ('Booking', 'How do I book a service immediately?', 'On Home, choose Instant, pick a helper and a duration, then continue to pay. An expert is on the way within minutes.', NULL, 5),
 ('Booking', 'How do I schedule a booking for later?', 'On Home, choose Schedule, pick a day, duration and start time, then continue to pay.', NULL, 6),
 ('Booking', 'How do I make daily or multiple bookings?', 'Book each visit from Schedule. Daily plans are coming soon.', NULL, 7),
 ('Booking', 'How do custom bookings work?', 'Tell us what you need in chat and our team will set it up for you.', 'chat', 8),
 ('Account', 'I want to change my registered mobile number', 'Each account is linked to one number. To use a new number, create a new account.', NULL, 9),
 ('Account', 'I want to change my email ID', 'Go to Profile, tap your name and edit your email address.', 'profile', 10),
 ('Account', 'I want to change my address', 'Go to Profile, then Saved addresses, and edit the address.', NULL, 11),
 ('Account', 'I want to add a new address', 'Go to Profile, then Saved addresses, and tap Add address.', NULL, 12),
 ('Payments', 'I am not able to make the payment', 'Check your internet connection and payment method. If the problem continues, restart the app or try another payment option.', 'chat', 13),
 ('Payments', 'How do offers work?', 'Offers apply automatically at checkout when your booking is eligible. See Offers for what you can use.', NULL, 14),
 ('Feedback', 'I want to report an issue with the expert', 'We''re sorry for the trouble. Please chat with us and share the details so our team can help.', 'chat', 15),
 ('Feedback', 'Report a safety incident', 'If something was damaged or lost during a service, chat with us and share the booking details. Our team will help you further.', 'chat', 16),
 ('Safety', 'How are experts verified?', 'Every expert is ID-verified and background-checked before joining, and trained and assessed before taking bookings.', NULL, 17),
 ('Safety', 'Do you record my home?', 'No. We never record inside your home.', NULL, 18);

INSERT INTO task_groups (title, included, not_included, display_order) VALUES
 ('House cleaning', ARRAY['Sweep and mop accessible floors', 'Dust and wipe furniture and wardrobes', 'Dust reachable walls, fans and ceilings', 'Change or rearrange existing bedding', 'Dispose of wet and dry household waste'], ARRAY['Cleaning unsafe or inaccessible areas', 'Any task that needs a ladder or working at height', 'Moving heavy furniture or appliances', 'Cleaning areas outside the home', 'Child, elderly, pet or medical care'], 1),
 ('Dusting & wiping', ARRAY['Dust shelves and furniture', 'Wipe counters, tables and decor', 'Clean window sills and grills', 'Remove reachable cobwebs', 'Wipe appliance exteriors'], ARRAY['Dusting ceilings or high areas', 'Using unstable stools or ladders', 'Chandeliers or fragile items', 'Exterior grills and windows', 'Stain removal or restoration'], 2),
 ('Bathroom cleaning', ARRAY['Clean mirrors and reachable walls', 'Clean the toilet seat, rim and lid', 'Scrub sinks and wipe fittings', 'Mop and dry the bathroom floor', 'Basic surface clean of the bathroom'], ARRAY['Hard stains, grout or acid wash', 'Ceilings and exhausts', 'Drain unclogging or dismantling', 'Handling biohazard waste', 'Electrical or open wiring work'], 3),
 ('Wash, fold & arrange', ARRAY['Separate clothes into whites and colours', 'Load detergent and run the machine', 'Dry clothes on a line or rack', 'Fold and arrange in cupboards', 'Tidy the laundry area afterwards'], ARRAY['Ironing or steaming clothes', 'Biohazard-stained clothes', 'Cleaning the washing machine or dryer', 'Advanced stain treatments', 'Hand washing bed sheets or footwear'], 4),
 ('Cleaning dishes', ARRAY['Wash regular household utensils', 'Scrub and clean the kitchen sink', 'Clean burners and wipe the stove top', 'Dispose of wet and dry kitchen waste', 'Leave the sink area clean and dry'], ARRAY['Chimney, degreasing or duct cleaning', 'Cleaning inside electrical appliances', 'Heavy scrubbing of burnt or old deposits', 'Handling broken glass or sharp waste', 'Specialised cookware handling'], 5),
 ('And many more', ARRAY['Clean reachable fans and cobwebs', 'Basic kitchen prep, washing and chopping', 'Clean the fridge', 'Organise wardrobes', 'Clean the kitchen slab and stove top', 'Clean interior windows', 'Arrange sofa cushions', 'Arrange tabletops, dining or study', 'Shine mirrors and taps'], '{}', 6);

UPDATE service_categories SET about = 'A verified helper cooks fresh, home-style meals in your kitchen, the way your family likes them.', duration_label = '1 hour',
    included = ARRAY['Up to 3 dishes per visit', 'Chopping, cooking and plating', 'Kitchen counter wiped after cooking'], not_included = ARRAY['Groceries', 'Deep cleaning of the kitchen'] WHERE slug = 'cooking';
UPDATE service_categories SET about = 'Everyday home cleaning by a trained helper. Floors, kitchen and dusting, done to a checklist.', duration_label = '1 hour',
    included = ARRAY['Sweeping and mopping', 'Dusting furniture and surfaces', 'Kitchen platform and sink', 'Bathroom wash basin and floor'], not_included = ARRAY['Window exteriors', 'Moving heavy furniture'] WHERE slug = 'cleaning';
UPDATE service_categories SET about = 'Gentle, trained caregivers who look after your little one while you get things done.', duration_label = '3 hours',
    included = ARRAY['Feeding and burping', 'Play and story time', 'Nap supervision', 'Updates to you after the visit'], not_included = ARRAY['Medical care', 'Cooking for the family'] WHERE slug = 'baby';
UPDATE service_categories SET about = 'Walks, play and feeding for your pet, by someone who is comfortable around animals.', duration_label = '45 minutes',
    included = ARRAY['Walk or playtime', 'Feeding and fresh water', 'Quick brush', 'Photo update for you'], not_included = ARRAY['Grooming and bathing', 'Vet visits'] WHERE slug = 'pets';
UPDATE service_categories SET about = 'Kind, everyday support for elders at home: company, small errands and help with daily routines.', duration_label = '3 hours',
    included = ARRAY['Companionship and conversation', 'Help with meals and medicine reminders', 'Light walking support', 'Small household errands'], not_included = ARRAY['Nursing or medical procedures', 'Overnight stay'] WHERE slug = 'elder';
UPDATE service_categories SET about = 'Washing, drying and folding at home with your own machine, handled neatly and with care.', duration_label = '1.5 hours',
    included = ARRAY['Sorting by colour and fabric', 'Machine wash and dry', 'Folding and stacking'], not_included = ARRAY['Ironing', 'Dry cleaning'] WHERE slug = 'laundry';
UPDATE service_categories SET about = 'One helper for the whole day. Cooking, cleaning and the little jobs in between, on your schedule.', duration_label = '8 hours',
    included = ARRAY['Cooking up to 2 meals', 'Cleaning and tidying', 'Laundry and dishes', 'Errands around the house'], not_included = ARRAY['Overnight stay', 'Heavy deep cleaning'] WHERE slug = 'full-day';
UPDATE service_categories SET about = 'The same trusted helper, every visit, for the whole month. Plan once and forget about it.', duration_label = '1 hour, daily',
    included = ARRAY['Same verified helper every day', 'Your choice of tasks, fixed once', 'Replacement if your helper is away', 'One monthly bill'], not_included = ARRAY['Weekly off days (6 days a week)', 'Groceries'] WHERE slug = 'monthly';
